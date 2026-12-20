cmake_minimum_required(VERSION 3.22.1)
project(qrkeep_ocr CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(NCNN_ROOT "" CACHE PATH "Prebuilt ncnn android-vulkan directory")

if(NOT NCNN_ROOT OR NOT EXISTS "${NCNN_ROOT}/${ANDROID_ABI}/lib/libncnn.a")
    message(FATAL_ERROR "ncnn prebuilt libraries not found for ${ANDROID_ABI} under NCNN_ROOT='${NCNN_ROOT}'")
endif()

set(NCNN_ABI_DIR "${NCNN_ROOT}/${ANDROID_ABI}")

add_library(qrkeep_ocr SHARED ocr_jni.cpp)

target_include_directories(qrkeep_ocr PRIVATE "${NCNN_ABI_DIR}/include")

target_compile_options(qrkeep_ocr PRIVATE -O2 -fno-rtti -fno-exceptions)

set(NCNN_CONFIG_FILE "${NCNN_ABI_DIR}/lib/cmake/ncnn/ncnnConfig.cmake")
if(EXISTS "${NCNN_CONFIG_FILE}")
    file(READ "${NCNN_CONFIG_FILE}" NCNN_CONFIG)
    if(NCNN_CONFIG MATCHES "set\\(NCNN_OPENMP ON\\)")
        target_link_options(qrkeep_ocr PRIVATE -fopenmp -static-openmp)
    endif()
endif()

target_link_libraries(qrkeep_ocr PRIVATE
    "${NCNN_ABI_DIR}/lib/libncnn.a"
    "${NCNN_ABI_DIR}/lib/libglslang.a"
    "${NCNN_ABI_DIR}/lib/libglslang-default-resource-limits.a"
    "${NCNN_ABI_DIR}/lib/libMachineIndependent.a"
    "${NCNN_ABI_DIR}/lib/libOSDependent.a"
    "${NCNN_ABI_DIR}/lib/libGenericCodeGen.a"
    "${NCNN_ABI_DIR}/lib/libSPIRV.a"
    android
    jnigraphics
    log
    dl)
