#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>

#include <ncnn/gpu.h>
#include <ncnn/net.h>
#include <ncnn/pipelinecache.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <fcntl.h>
#include <fstream>
#include <memory>
#include <string>
#include <unistd.h>
#include <vector>

#define LOG_TAG "OcrNcnn"

namespace {

constexpr int kDetDefaultMaxSide = 768;
constexpr int kDetMinLongSide = 1280;
constexpr int kRecHeight = 48;
constexpr int kRecMinWidth = 320;
constexpr int kRecMaxWidth = 1600;
constexpr int kMaxBoxes = 24;
constexpr size_t kMaxBinaryFileBytes = 32 * 1024 * 1024;
constexpr float kDetThreshold = 0.3f;
constexpr float kDetBoxThreshold = 0.6f;
constexpr float kDetUnclipRatio = 1.5f;

struct RecModel {
    std::string id;
    ncnn::Net net;
    std::vector<std::u16string> keys;
};

struct Engine {
    ncnn::Net det;
    std::unique_ptr<RecModel> rec;
    ncnn::PipelineCache* pipeline_cache = nullptr;
    std::string cache_path;
    std::string backend_info;
    std::string gpu_name;
    bool ready = false;
    bool use_gpu = false;
    bool cache_loaded = false;
    bool cache_hit_on_start = false;
    int gpu_count = 0;
    long long gpu_ms = 0;
    long long det_load_ms = 0;
    long long rec_load_ms = 0;
    long long warmup_ms = 0;
    long long init_ms = 0;
    size_t cache_bytes = 0;

    ~Engine() {
        det.clear();
        rec.reset();
        delete pipeline_cache;
        pipeline_cache = nullptr;
    }
};

struct Box {
    float left;
    float top;
    float right;
    float bottom;
    float score;
};

struct LockedBitmap {
    void* pixels = nullptr;
    AndroidBitmapInfo info{};
    JNIEnv* env = nullptr;
    jobject bitmap = nullptr;

    bool lock(JNIEnv* jni, jobject target) {
        env = jni;
        bitmap = target;
        if (AndroidBitmap_getInfo(jni, target, &info) != 0) {
            return false;
        }
        if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
            return false;
        }
        if (AndroidBitmap_lockPixels(jni, target, &pixels) != 0) {
            pixels = nullptr;
            return false;
        }
        return true;
    }

    void unlock() {
        if (pixels != nullptr && env != nullptr) {
            AndroidBitmap_unlockPixels(env, bitmap);
            pixels = nullptr;
        }
    }

    ~LockedBitmap() {
        unlock();
    }
};

long long elapsed_ms(std::chrono::steady_clock::time_point started) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - started).count();
}

std::string to_string(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return std::string();
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return std::string();
    }
    if (chars == nullptr) {
        return std::string();
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

std::u16string to_u16string(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return std::u16string();
    }
    const jsize length = env->GetStringLength(value);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return std::u16string();
    }
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return std::u16string();
    }
    if (chars == nullptr) {
        return std::u16string();
    }
    std::u16string out(reinterpret_cast<const char16_t*>(chars),
                       static_cast<size_t>(length));
    env->ReleaseStringChars(value, chars);
    return out;
}

bool read_binary_file(const std::string& path, std::vector<unsigned char>& data) {
    if (path.empty()) {
        return false;
    }
    std::ifstream input(path, std::ios::binary);
    if (!input) {
        return false;
    }
    input.seekg(0, std::ios::end);
    std::streamoff size = input.tellg();
    if (size <= 0 || static_cast<size_t>(size) > kMaxBinaryFileBytes) {
        return false;
    }
    input.seekg(0, std::ios::beg);
    data.resize(static_cast<size_t>(size));
    input.read(reinterpret_cast<char*>(data.data()), size);
    return static_cast<bool>(input);
}

bool write_binary_file_atomic(const std::string& path, const std::vector<unsigned char>& data) {
    if (path.empty() || data.empty()) {
        return false;
    }
    const std::string temp = path + ".tmp";
    int fd = ::open(temp.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) {
        return false;
    }
    size_t written = 0;
    while (written < data.size()) {
        ssize_t result = ::write(fd, data.data() + written, data.size() - written);
        if (result < 0) {
            if (errno == EINTR) {
                continue;
            }
            ::close(fd);
            ::unlink(temp.c_str());
            return false;
        }
        if (result == 0) {
            ::close(fd);
            ::unlink(temp.c_str());
            return false;
        }
        written += static_cast<size_t>(result);
    }
    const bool synced = ::fsync(fd) == 0;
    const bool closed = ::close(fd) == 0;
    if (!synced || !closed) {
        ::unlink(temp.c_str());
        return false;
    }
    if (::rename(temp.c_str(), path.c_str()) != 0) {
        ::unlink(temp.c_str());
        return false;
    }
    return true;
}

std::vector<std::u16string> split_keys(const std::u16string& text) {
    std::vector<std::u16string> keys;
    size_t start = 0;
    while (true) {
        size_t end = text.find(u'\n', start);
        std::u16string line = end == std::u16string::npos
                ? text.substr(start) : text.substr(start, end - start);
        if (!line.empty() && line.back() == u'\r') {
            line.pop_back();
        }
        keys.push_back(std::move(line));
        if (end == std::u16string::npos) {
            break;
        }
        start = end + 1;
    }
    if (!keys.empty() && keys.back().empty() && !text.empty() && text.back() == u'\n') {
        keys.pop_back();
    }
    return keys;
}

std::string init_gpu_info(int& gpu_count) {
    struct GpuInfoCache {
        int count = 0;
        std::string name = "cpu";
    };
    static const GpuInfoCache cached = [] {
        GpuInfoCache info;
        int ret = ncnn::create_gpu_instance();
        info.count = ret == 0 ? ncnn::get_gpu_count() : 0;
        if (info.count > 0) {
            const ncnn::GpuInfo& gpu = ncnn::get_gpu_info(0);
            const char* name = gpu.device_name();
            info.name = name == nullptr ? "vulkan" : std::string(name);
        }
        return info;
    }();
    gpu_count = cached.count;
    return cached.name;
}

void detect_postprocess(const float* prob, int width, int height, std::vector<Box>& boxes) {
    const int total = width * height;
    if (prob == nullptr || total <= 0) {
        return;
    }
    static thread_local std::vector<uint8_t> mask;
    mask.assign(total, 0);
    for (int i = 0; i < total; i++) {
        if (prob[i] > kDetThreshold) {
            mask[i] = 1;
        }
    }

    struct StackPoint {
        int x;
        int y;
    };
    std::vector<StackPoint> stack;
    stack.reserve(2048);
    for (int start = 0; start < total; start++) {
        if (mask[start] != 1) {
            continue;
        }
        mask[start] = 2;
        stack.clear();
        stack.push_back(StackPoint{start % width, start / width});
        int min_x = width;
        int max_x = -1;
        int min_y = height;
        int max_y = -1;
        int count = 0;
        double sum = 0.0;
        while (!stack.empty()) {
            StackPoint point = stack.back();
            stack.pop_back();
            int x = point.x;
            int y = point.y;
            int index = y * width + x;
            count++;
            sum += prob[index];
            if (x < min_x) min_x = x;
            if (x > max_x) max_x = x;
            if (y < min_y) min_y = y;
            if (y > max_y) max_y = y;
            for (int dy = -1; dy <= 1; dy++) {
                int ny = y + dy;
                if (ny < 0 || ny >= height) {
                    continue;
                }
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) {
                        continue;
                    }
                    int nx = x + dx;
                    if (nx < 0 || nx >= width) {
                        continue;
                    }
                    int neighbor = ny * width + nx;
                    if (mask[neighbor] == 1) {
                        mask[neighbor] = 2;
                        stack.push_back(StackPoint{nx, ny});
                    }
                }
            }
        }
        float mean = static_cast<float>(sum / std::max(1, count));
        int box_w = max_x - min_x + 1;
        int box_h = max_y - min_y + 1;
        if (count < 10 || box_w < 6 || box_h < 4 || mean < kDetBoxThreshold) {
            continue;
        }
        float area = static_cast<float>(box_w) * static_cast<float>(box_h);
        float perimeter = 2.0f * (static_cast<float>(box_w) + static_cast<float>(box_h));
        float delta = area * kDetUnclipRatio / std::max(1.0f, perimeter);
        float left = (min_x - delta) / static_cast<float>(width);
        float top = (min_y - delta) / static_cast<float>(height);
        float right = (max_x + 1 + delta) / static_cast<float>(width);
        float bottom = (max_y + 1 + delta) / static_cast<float>(height);
        left = std::max(0.0f, std::min(1.0f, left));
        top = std::max(0.0f, std::min(1.0f, top));
        right = std::max(0.0f, std::min(1.0f, right));
        bottom = std::max(0.0f, std::min(1.0f, bottom));
        if (right - left < 0.005f || bottom - top < 0.003f) {
            continue;
        }
        boxes.push_back(Box{left, top, right, bottom, mean});
    }

    if (static_cast<int>(boxes.size()) > kMaxBoxes) {
        std::stable_sort(boxes.begin(), boxes.end(), [](const Box& a, const Box& b) {
            return a.score > b.score;
        });
        boxes.resize(kMaxBoxes);
    }
    std::sort(boxes.begin(), boxes.end(), [](const Box& a, const Box& b) {
        if (a.top != b.top) {
            return a.top < b.top;
        }
        return a.left < b.left;
    });
}

bool run_det_warmup(Engine* engine, int width, int height) {
    ncnn::Mat in;
    in.create(width, height, 3);
    in.fill(0.0f);
    ncnn::Extractor ex = engine->det.create_extractor();
    if (ex.input("input", in) != 0) {
        return false;
    }
    ncnn::Mat out;
    return ex.extract("output", out) == 0;
}

bool run_rec_warmup(RecModel* rec, int width) {
    ncnn::Mat in;
    in.create(width, kRecHeight, 3);
    in.fill(0.0f);
    ncnn::Extractor ex = rec->net.create_extractor();
    if (ex.input("input", in) != 0) {
        return false;
    }
    ncnn::Mat out;
    return ex.extract("output", out) == 0;
}

void update_backend_info(Engine* engine) {
    const char* cache_state;
    if (!engine->use_gpu) {
        cache_state = "off";
    } else if (engine->cache_hit_on_start) {
        cache_state = "hit";
    } else if (engine->cache_loaded) {
        cache_state = "compiled";
    } else {
        cache_state = "miss";
    }
    const char* active_id = engine->rec ? engine->rec->id.c_str() : "";
    char buffer[448];
    snprintf(
            buffer,
            sizeof(buffer),
            "%s %s cache=%s %zuKB init=%lldms gpu=%lldms det=%lldms rec=%lldms warm=%lldms rec_model=%s",
            engine->use_gpu ? "vulkan" : "cpu",
            engine->gpu_name.c_str(),
            cache_state,
            engine->cache_bytes / 1024,
            engine->init_ms,
            engine->gpu_ms,
            engine->det_load_ms,
            engine->rec_load_ms,
            engine->warmup_ms,
            active_id);
    engine->backend_info = buffer;
}

bool init_engine(Engine* engine, AAssetManager* assets,
                 const std::string& det_param, const std::string& det_bin,
                 const std::string& rec_id,
                 const std::string& rec_param,
                 const std::string& rec_bin,
                 const std::u16string& rec_keys,
                 const std::string& cache_path,
                 bool allow_vulkan) {
    const auto init_started = std::chrono::steady_clock::now();
    const auto gpu_started = init_started;
    engine->gpu_count = 0;
    if (allow_vulkan) {
        engine->gpu_name = init_gpu_info(engine->gpu_count);
        engine->use_gpu = engine->gpu_count > 0;
    } else {
        engine->gpu_name = "cpu";
        engine->use_gpu = false;
    }
    engine->cache_path = cache_path;
    engine->gpu_ms = elapsed_ms(gpu_started);

    if (engine->use_gpu) {
        const ncnn::VulkanDevice* vkdev = ncnn::get_gpu_device();
        if (vkdev != nullptr) {
            engine->pipeline_cache = new ncnn::PipelineCache(vkdev);
            std::vector<unsigned char> data;
            if (read_binary_file(cache_path, data)) {
                if (engine->pipeline_cache->load_cache(data) == 0) {
                    engine->cache_loaded = true;
                    engine->cache_hit_on_start = true;
                    engine->cache_bytes = data.size();
                } else {
                    __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "pipeline cache load failed");
                }
            }
            engine->det.opt.pipeline_cache = engine->pipeline_cache;
        }
    }

    engine->det.opt.use_vulkan_compute = engine->use_gpu;

    const auto det_started = std::chrono::steady_clock::now();
    int det_param_ret = engine->det.load_param(assets, det_param.c_str());
    int det_model_ret = engine->det.load_model(assets, det_bin.c_str());
    const bool det_loaded = det_param_ret == 0 && det_model_ret == 0;
    engine->det_load_ms = elapsed_ms(det_started);
    const auto rec_started = std::chrono::steady_clock::now();
    bool rec_ok = true;
    engine->rec.reset(new RecModel());
    engine->rec->id = rec_id;
    engine->rec->keys = split_keys(rec_keys);
    if (engine->rec->keys.size() < 2) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                "invalid keys for model %s", engine->rec->id.c_str());
        rec_ok = false;
    }
    int rec_param_ret = -1;
    int rec_model_ret = -1;
    if (rec_ok) {
        engine->rec->net.opt.use_vulkan_compute = engine->use_gpu;
        if (engine->use_gpu && engine->pipeline_cache != nullptr) {
            engine->rec->net.opt.pipeline_cache = engine->pipeline_cache;
        }
        rec_param_ret = engine->rec->net.load_param(assets, rec_param.c_str());
        rec_model_ret = engine->rec->net.load_model(assets, rec_bin.c_str());
        if (rec_param_ret != 0 || rec_model_ret != 0) {
            __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                    "load failed rec=%s param=%d model=%d",
                    engine->rec->id.c_str(), rec_param_ret, rec_model_ret);
            rec_ok = false;
        }
    }
    engine->rec_load_ms = elapsed_ms(rec_started);
    if (!det_loaded || !rec_ok) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "load failed det_param=%d det_model=%d rec_param=%d rec_model=%d",
                det_param_ret,
                det_model_ret,
                rec_param_ret,
                rec_model_ret);
        return false;
    }
    engine->init_ms = elapsed_ms(init_started);
    engine->ready = true;
    update_backend_info(engine);
    __android_log_print(
            ANDROID_LOG_INFO,
            LOG_TAG,
            "ready gpu_count=%d device=%s compute=%s rec_model=%s cache=%s gpu_ms=%lld det_ms=%lld rec_ms=%lld",
            engine->gpu_count,
            engine->gpu_name.c_str(),
            engine->use_gpu ? "vulkan" : "cpu",
            engine->rec->id.c_str(),
            engine->cache_hit_on_start ? "hit" : "miss",
            engine->gpu_ms,
            engine->det_load_ms,
            engine->rec_load_ms);
    return true;
}

bool warmup_engine(Engine* engine) {
    if (engine == nullptr || !engine->ready) {
        return false;
    }
    const auto started = std::chrono::steady_clock::now();
    const bool cache_hit = engine->use_gpu && engine->cache_hit_on_start
            && engine->cache_loaded && engine->cache_bytes > 0;
    if (cache_hit) {
        bool validated = run_det_warmup(engine, 224, 512)
                && engine->rec && run_rec_warmup(engine->rec.get(), 320);
        engine->warmup_ms = elapsed_ms(started);
        engine->init_ms += engine->warmup_ms;
        update_backend_info(engine);
        if (!validated) {
            __android_log_print(
                    ANDROID_LOG_ERROR,
                    LOG_TAG,
                    "warmup validation failed cache_kb=%zu",
                    engine->cache_bytes / 1024);
            return false;
        }
        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "warmup validated cache_loaded=1 ms=%lld cache_kb=%zu",
                engine->warmup_ms,
                engine->cache_bytes / 1024);
        return true;
    }
    const size_t size_before = engine->pipeline_cache ? engine->pipeline_cache->size() : 0;
    if (engine->use_gpu) {
        bool ok = engine->rec
                && run_det_warmup(engine, 576, 1280)
                && run_det_warmup(engine, 736, 1280)
                && run_det_warmup(engine, 448, 768)
                && run_det_warmup(engine, 224, 512)
                && run_rec_warmup(engine->rec.get(), 320)
                && run_rec_warmup(engine->rec.get(), 640);
        if (!ok) {
            engine->warmup_ms = elapsed_ms(started);
            engine->init_ms += engine->warmup_ms;
            update_backend_info(engine);
            __android_log_print(
                    ANDROID_LOG_ERROR,
                    LOG_TAG,
                    "warmup inference failed ms=%lld",
                    engine->warmup_ms);
            return false;
        }
    }
    engine->warmup_ms = elapsed_ms(started);

    if (engine->pipeline_cache != nullptr) {
        const size_t size_after = engine->pipeline_cache->size();
        const bool need_save = !engine->cache_loaded || size_after != size_before
                || engine->cache_bytes == 0;
        if (need_save) {
            std::vector<unsigned char> data;
            if (engine->pipeline_cache->save_cache(data) == 0 && !data.empty()) {
                if (write_binary_file_atomic(engine->cache_path, data)) {
                    engine->cache_bytes = data.size();
                    engine->cache_loaded = true;
                } else {
                    __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "pipeline cache save failed");
                }
            }
        }
    }
    engine->init_ms += engine->warmup_ms;
    update_backend_info(engine);
    __android_log_print(
            ANDROID_LOG_INFO,
            LOG_TAG,
            "warmup ms=%lld cache_loaded=%d cache_kb=%zu",
            engine->warmup_ms,
            engine->cache_loaded ? 1 : 0,
            engine->cache_bytes / 1024);
    return true;
}

jfloatArray detect_bitmap(JNIEnv* env, Engine* engine, jobject bitmap, int max_side) {
    LockedBitmap lock;
    if (!lock.lock(env, bitmap)) {
        return nullptr;
    }
    const int src_w = static_cast<int>(lock.info.width);
    const int src_h = static_cast<int>(lock.info.height);
    if (src_w <= 0 || src_h <= 0) {
        return nullptr;
    }
    if (max_side <= 0) {
        max_side = kDetDefaultMaxSide;
    }
    max_side = std::max(160, std::min(2048, max_side));
    const int src_max = std::max(src_w, src_h);
    int target_long = src_max;
    if (src_max > max_side) {
        target_long = max_side;
    } else if (src_max >= 640 && src_max < kDetMinLongSide) {
        target_long = std::min(max_side, kDetMinLongSide);
    }
    const float scale = static_cast<float>(target_long) / static_cast<float>(src_max);
    const int target_w = std::max(32, static_cast<int>(src_w * scale) / 32 * 32);
    const int target_h = std::max(32, static_cast<int>(src_h * scale) / 32 * 32);

    ncnn::Mat in = ncnn::Mat::from_pixels_resize(
            static_cast<const unsigned char*>(lock.pixels),
            ncnn::Mat::PIXEL_RGBA2BGR,
            src_w,
            src_h,
            static_cast<int>(lock.info.stride),
            target_w,
            target_h);
    lock.unlock();
    if (in.empty()) {
        return nullptr;
    }
    const float det_mean[3] = {0.485f * 255.0f, 0.456f * 255.0f, 0.406f * 255.0f};
    const float det_norm[3] = {
            1.0f / (0.229f * 255.0f),
            1.0f / (0.224f * 255.0f),
            1.0f / (0.225f * 255.0f)
    };
    in.substract_mean_normalize(det_mean, det_norm);

    const auto started = std::chrono::steady_clock::now();
    ncnn::Extractor ex = engine->det.create_extractor();
    if (ex.input("input", in) != 0) {
        return nullptr;
    }
    ncnn::Mat out;
    if (ex.extract("output", out) != 0 || out.empty()) {
        return nullptr;
    }
    if (out.dims != 2 && out.dims != 3) {
        return nullptr;
    }
    const long long elapsed = elapsed_ms(started);

    const ncnn::Mat prob_mat = out.dims == 3 ? out.channel(0) : out;
    const float* prob = prob_mat;
    std::vector<Box> boxes;
    detect_postprocess(prob, out.w, out.h, boxes);

    static std::atomic<int> call_count(0);
    int call = call_count.fetch_add(1);
    if (call < 4) {
        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "detect msg_ms=%lld target=%dx%d out_dims=%d out=%dx%dx%d boxes=%zu",
                elapsed,
                target_w,
                target_h,
                out.dims,
                out.w,
                out.h,
                out.c,
                boxes.size());
    }

    const size_t count = boxes.size();
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(count * 5));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    if (result == nullptr) {
        return nullptr;
    }
    if (count > 0) {
        std::vector<jfloat> flat(count * 5);
        for (size_t i = 0; i < count; i++) {
            const Box& box = boxes[i];
            flat[i * 5] = box.left;
            flat[i * 5 + 1] = box.top;
            flat[i * 5 + 2] = box.right;
            flat[i * 5 + 3] = box.bottom;
            flat[i * 5 + 4] = box.score;
        }
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(flat.size()), flat.data());
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }
    }
    return result;
}

jstring recognize_bitmap(JNIEnv* env, Engine* engine, jobject bitmap) {
    LockedBitmap lock;
    if (!lock.lock(env, bitmap)) {
        return nullptr;
    }
    const int src_w = static_cast<int>(lock.info.width);
    const int src_h = static_cast<int>(lock.info.height);
    if (src_w <= 0 || src_h <= 0) {
        return nullptr;
    }
    const double aspect = static_cast<double>(src_w) / static_cast<double>(src_h);
    int img_w = std::max(1, static_cast<int>(std::lround(kRecHeight * aspect)));
    int target_w = std::max(kRecMinWidth, ((img_w + 31) / 32) * 32);
    if (target_w > kRecMaxWidth) {
        target_w = kRecMaxWidth;
    }
    if (img_w > target_w) {
        img_w = target_w;
    }

    ncnn::Mat resized = ncnn::Mat::from_pixels_resize(
            static_cast<const unsigned char*>(lock.pixels),
            ncnn::Mat::PIXEL_RGBA2BGR,
            src_w,
            src_h,
            static_cast<int>(lock.info.stride),
            img_w,
            kRecHeight);
    lock.unlock();
    if (resized.empty()) {
        return nullptr;
    }
    const float rec_mean[3] = {127.5f, 127.5f, 127.5f};
    const float rec_norm[3] = {1.0f / 127.5f, 1.0f / 127.5f, 1.0f / 127.5f};
    resized.substract_mean_normalize(rec_mean, rec_norm);

    ncnn::Mat in;
    if (img_w < target_w) {
        ncnn::copy_make_border(
                resized, in, 0, 0, 0, target_w - img_w, ncnn::BORDER_CONSTANT, 0.0f);
    } else {
        in = resized;
    }

    if (!engine->rec) {
        return nullptr;
    }
    RecModel* rec = engine->rec.get();
    const auto started = std::chrono::steady_clock::now();
    ncnn::Extractor ex = rec->net.create_extractor();
    if (ex.input("input", in) != 0) {
        return nullptr;
    }
    ncnn::Mat out;
    if (ex.extract("output", out) != 0 || out.empty()) {
        return nullptr;
    }
    const long long elapsed = elapsed_ms(started);

    int rows = 0;
    int cols = 0;
    const float* data = nullptr;
    ncnn::Mat out_channel;
    if (out.dims == 2) {
        rows = out.h;
        cols = out.w;
        data = out;
    } else if (out.dims == 3 && out.c == 1) {
        rows = out.h;
        cols = out.w;
        out_channel = out.channel(0);
        data = out_channel;
    } else {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "unexpected rec output dims=%d w=%d h=%d c=%d",
                out.dims,
                out.w,
                out.h,
                out.c);
        return nullptr;
    }
    if (rows <= 0 || cols <= 0 || data == nullptr) {
        return nullptr;
    }

    std::u16string text;
    text.reserve(64);
    int previous = -1;
    int emitted = 0;
    for (int i = 0; i < rows; i++) {
        const float* row = data + static_cast<size_t>(i) * cols;
        int best = 0;
        float best_score = row[0];
        for (int j = 1; j < cols; j++) {
            float score = row[j];
            if (score > best_score) {
                best_score = score;
                best = j;
            }
        }
        if (best == previous) {
            continue;
        }
        previous = best;
        if (best <= 0) {
            continue;
        }
        if (best < static_cast<int>(rec->keys.size())) {
            text += rec->keys[best];
            emitted++;
        }
    }

    static std::atomic<int> rec_calls(0);
    int rec_call = rec_calls.fetch_add(1);
    if (rec_call < 4) {
        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "recognize msg_ms=%lld input=%dx%d out_dims=%d out=%dx%dx%d emitted=%d",
                elapsed,
                target_w,
                kRecHeight,
                out.dims,
                out.w,
                out.h,
                out.c,
                emitted);
    }
    jstring result;
    if (text.empty()) {
        result = env->NewStringUTF("");
    } else {
        result = env->NewString(
                reinterpret_cast<const jchar*>(text.data()),
                static_cast<jsize>(text.size()));
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return result;
}

}

extern "C" JNIEXPORT jlong JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeCreate(
        JNIEnv* env, jclass, jobject asset_manager,
        jstring det_param, jstring det_bin,
        jstring rec_id, jstring rec_param,
        jstring rec_bin, jstring rec_keys,
        jstring cache_path, jboolean use_vulkan) {
    if (asset_manager == nullptr) {
        return 0;
    }
    AAssetManager* manager = AAssetManager_fromJava(env, asset_manager);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return 0;
    }
    if (manager == nullptr) {
        return 0;
    }
    Engine* engine = new Engine();
    if (!init_engine(
                engine,
                manager,
                to_string(env, det_param),
                to_string(env, det_bin),
                to_string(env, rec_id),
                to_string(env, rec_param),
                to_string(env, rec_bin),
                to_u16string(env, rec_keys),
                to_string(env, cache_path),
                use_vulkan == JNI_TRUE)) {
        delete engine;
        return 0;
    }
    return reinterpret_cast<jlong>(engine);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeWarmup(
        JNIEnv*, jclass, jlong handle) {
    Engine* engine = reinterpret_cast<Engine*>(handle);
    if (engine == nullptr || !engine->ready) {
        return JNI_FALSE;
    }
    return warmup_engine(engine) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeDetect(
        JNIEnv* env, jclass, jlong handle, jobject bitmap, jint max_side) {
    Engine* engine = reinterpret_cast<Engine*>(handle);
    if (engine == nullptr || !engine->ready || bitmap == nullptr) {
        return nullptr;
    }
    return detect_bitmap(env, engine, bitmap, max_side);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeRecognize(
        JNIEnv* env, jclass, jlong handle, jobject bitmap) {
    Engine* engine = reinterpret_cast<Engine*>(handle);
    if (engine == nullptr || !engine->ready || bitmap == nullptr) {
        return nullptr;
    }
    return recognize_bitmap(env, engine, bitmap);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeBackendInfo(
        JNIEnv* env, jclass, jlong handle) {
    Engine* engine = reinterpret_cast<Engine*>(handle);
    jstring result = env->NewStringUTF(engine == nullptr ? "not ready" : engine->backend_info.c_str());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_noonomyen_qrcodekeeper_ocr_NcnnOcrBackend_nativeClose(
        JNIEnv*, jclass, jlong handle) {
    Engine* engine = reinterpret_cast<Engine*>(handle);
    delete engine;
}
