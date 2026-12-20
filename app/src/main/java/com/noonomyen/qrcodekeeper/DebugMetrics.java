package com.noonomyen.qrcodekeeper;

import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

final class DebugMetrics {

    private static final int CLK_TCK = sysconf(OsConstants._SC_CLK_TCK, 100);
    private static final int PAGE_SIZE_KB = Math.max(1,
            sysconf(OsConstants._SC_PAGESIZE, 4096) / 1024);

    private static final String[] GPU_BUSY_PERCENT_PATHS = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/drm/card0/device/gpu_busy_percent",
            "/sys/kernel/gpu/gpu_busy_percent",
            "/sys/class/misc/mali0/device/gpu_utilization",
            "/sys/kernel/gpu/gpu_busy"
    };
    private static final String GPU_BUSY_PAIR_PATH = "/sys/class/kgsl/kgsl-3d0/gpubusy";
    private static final String GPU_LOAD_PATH = "/sys/devices/gpu.0/load";
    private static volatile String cachedGpuBusyPath;
    private static volatile int gpuProbeMode;
    private static volatile boolean procStatUnavailable;
    private static volatile boolean meminfoUnavailable;
    private static volatile boolean selfStatUnavailable;
    private static volatile boolean selfStatmUnavailable;
    private static volatile boolean selfStatusUnavailable;

    private long lastCpuTicks = -1;
    private long lastSampleMs = -1;
    private long lastSysTotal = -1;
    private long lastSysIdle = -1;

    private static int sysconf(int name, int fallback) {
        try {
            long value = Os.sysconf(name);
            return value > 0 && value <= Integer.MAX_VALUE ? (int) value : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    volatile float cpuPercent;
    volatile float sysCpuPercent;
    volatile float gpuPercent = -1f;
    volatile int rssMb;
    volatile int memTotalMb;
    volatile int memUsedMb;
    volatile int threads;

    void sample() {
        long now = SystemClock.elapsedRealtime();
        long ticks = readCpuTicks();
        if (lastCpuTicks >= 0 && ticks >= lastCpuTicks && lastSampleMs > 0 && now > lastSampleMs) {
            double seconds = (now - lastSampleMs) / 1000.0;
            double deltaTicks = ticks - lastCpuTicks;
            cpuPercent = (float) (deltaTicks / CLK_TCK / seconds * 100.0);
        }
        if (ticks >= 0) {
            lastCpuTicks = ticks;
            lastSampleMs = now;
        }
        sampleSystemCpu();
        sampleMemory();
        gpuPercent = readGpuPercent();
        threads = readThreads();
    }

    private void sampleSystemCpu() {
        if (procStatUnavailable) {
            return;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = reader.readLine();
            if (line == null || !line.startsWith("cpu ")) {
                return;
            }
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 5) {
                return;
            }
            long total = 0;
            long idle = 0;
            for (int i = 1; i < parts.length && i < 9; i++) {
                long value = Long.parseLong(parts[i]);
                total += value;
                if (i == 4 || i == 5) {
                    idle += value;
                }
            }
            if (lastSysTotal >= 0 && total > lastSysTotal) {
                long totalDelta = total - lastSysTotal;
                long idleDelta = Math.max(0, idle - lastSysIdle);
                sysCpuPercent = (float) ((totalDelta - idleDelta) * 100.0 / totalDelta);
            }
            lastSysTotal = total;
            lastSysIdle = idle;
        } catch (IOException | RuntimeException ignored) {
            procStatUnavailable = true;
        }
    }

    private void sampleMemory() {
        rssMb = readRssMb();
        if (meminfoUnavailable) {
            return;
        }
        int totalKb = 0;
        int availableKb = 0;
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    totalKb = parseKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    availableKb = parseKb(line);
                }
                if (totalKb > 0 && availableKb > 0) {
                    break;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            meminfoUnavailable = true;
        }
        if (totalKb > 0) {
            memTotalMb = totalKb / 1024;
            memUsedMb = Math.max(0, (totalKb - availableKb) / 1024);
        }
    }

    private static int parseKb(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2) {
            return 0;
        }
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static float readGpuPercent() {
        int mode = gpuProbeMode;
        if (mode == 4) {
            return -1f;
        }
        if (mode == 1) {
            String path = cachedGpuBusyPath;
            if (path != null) {
                float parsed = parseGpuPercent(readFirstLine(path));
                if (parsed >= 0f) {
                    return parsed;
                }
            }
            cachedGpuBusyPath = null;
            gpuProbeMode = 0;
        } else if (mode == 2) {
            float pairValue = readGpuPairPercent();
            if (pairValue >= 0f) {
                return pairValue;
            }
            gpuProbeMode = 0;
        } else if (mode == 3) {
            float loadValue = readGpuLoadPercent();
            if (loadValue >= 0f) {
                return loadValue;
            }
            gpuProbeMode = 0;
        }
        for (String path : GPU_BUSY_PERCENT_PATHS) {
            float parsed = parseGpuPercent(readFirstLine(path));
            if (parsed >= 0f) {
                cachedGpuBusyPath = path;
                gpuProbeMode = 1;
                return parsed;
            }
        }
        float pairValue = readGpuPairPercent();
        if (pairValue >= 0f) {
            gpuProbeMode = 2;
            return pairValue;
        }
        float loadValue = readGpuLoadPercent();
        if (loadValue >= 0f) {
            gpuProbeMode = 3;
            return loadValue;
        }
        gpuProbeMode = 4;
        return -1f;
    }

    private static float readGpuPairPercent() {
        String pair = readFirstLine(GPU_BUSY_PAIR_PATH);
        if (pair == null) {
            return -1f;
        }
        String[] parts = pair.trim().split("\\s+");
        if (parts.length < 2) {
            return -1f;
        }
        try {
            long busy = Long.parseLong(parts[0]);
            long total = Long.parseLong(parts[1]);
            if (total > 0) {
                return Math.max(0f, Math.min(100f, busy * 100f / total));
            }
            if (busy == 0) {
                return 0f;
            }
        } catch (NumberFormatException ignored) {
        }
        return -1f;
    }

    private static float readGpuLoadPercent() {
        String load = readFirstLine(GPU_LOAD_PATH);
        if (load == null) {
            return -1f;
        }
        try {
            float value = Float.parseFloat(load.trim()) / 10f;
            return Math.max(0f, Math.min(100f, value));
        } catch (NumberFormatException e) {
            return -1f;
        }
    }

    private static float parseGpuPercent(String raw) {
        if (raw == null) {
            return -1f;
        }
        String value = raw.replace("%", "").trim();
        try {
            return Math.max(0f, Math.min(100f, Float.parseFloat(value)));
        } catch (NumberFormatException e) {
            return -1f;
        }
    }

    private static String readFirstLine(String path) {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            return reader.readLine();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static long readCpuTicks() {
        if (selfStatUnavailable) {
            return -1;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String line = reader.readLine();
            if (line == null) {
                return -1;
            }
            int close = line.lastIndexOf(')');
            if (close < 0) {
                return -1;
            }
            String[] parts = line.substring(close + 2).trim().split("\\s+");
            if (parts.length < 13) {
                return -1;
            }
            long utime = Long.parseLong(parts[11]);
            long stime = Long.parseLong(parts[12]);
            return utime + stime;
        } catch (IOException | RuntimeException e) {
            selfStatUnavailable = true;
            return -1;
        }
    }

    private static int readRssMb() {
        if (selfStatmUnavailable) {
            return 0;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/statm"))) {
            String line = reader.readLine();
            if (line == null) {
                return 0;
            }
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 2) {
                return 0;
            }
            long residentPages = Long.parseLong(parts[1]);
            return (int) ((residentPages * PAGE_SIZE_KB) / 1024L);
        } catch (IOException | RuntimeException e) {
            selfStatmUnavailable = true;
            return 0;
        }
    }

    private static int readThreads() {
        if (selfStatusUnavailable) {
            return 0;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("Threads:")) {
                    return Integer.parseInt(line.substring(8).trim());
                }
            }
        } catch (IOException | RuntimeException ignored) {
            selfStatusUnavailable = true;
        }
        return 0;
    }
}
