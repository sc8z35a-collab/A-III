cmake_minimum_required(VERSION 3.22.1)
project(bista_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Locate glslc inside Android NDK shader-tools
set(GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/linux-x86_64/glslc")
if(NOT EXISTS "${GLSLC_EXECUTABLE}")
    find_program(GLSLC_EXECUTABLE glslc REQUIRED)
endif()

set(SHADER_SRC "${CMAKE_CURRENT_SOURCE_DIR}/shaders/bista_isp_bench.comp")
set(GEN_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${GEN_DIR}")
set(SHADER_SPV "${GEN_DIR}/bista_isp_bench.spv")
set(SHADER_HDR "${GEN_DIR}/bista_isp_bench_spv.h")

add_custom_command(
    OUTPUT "${SHADER_SPV}"
    COMMAND "${GLSLC_EXECUTABLE}" --target-env=vulkan1.3 -O "${SHADER_SRC}" -o "${SHADER_SPV}"
    DEPENDS "${SHADER_SRC}"
    COMMENT "Compiling bista_isp_bench.comp to Vulkan 1.3 SPIR-V"
)

add_custom_command(
    OUTPUT "${SHADER_HDR}"
    COMMAND "${CMAKE_COMMAND}"
        -DINPUT=${SHADER_SPV}
        -DOUTPUT=${SHADER_HDR}
        -DSYMBOL=kBistaIspBenchSpv
        -P "${CMAKE_CURRENT_SOURCE_DIR}/bin2header.cmake"
    DEPENDS "${SHADER_SPV}" "${CMAKE_CURRENT_SOURCE_DIR}/bin2header.cmake"
    COMMENT "Embedding SPIR-V bytecode into bista_isp_bench_spv.h"
)

add_library(bista_native SHARED
    bista_jni.cpp
    bista_camera_ndk.cpp
    bista_vulkan_lab.cpp
    bista_storage_adpf.cpp
    bista_imu_sync.cpp
    "${SHADER_HDR}"
)

target_include_directories(bista_native PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${GEN_DIR}"
)

target_compile_definitions(bista_native PRIVATE
    VK_USE_PLATFORM_ANDROID_KHR=1
)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(bista_native PRIVATE -O3 -march=armv8.2-a+fp16)
endif()

# Enforce 16KB ELF page alignment for Android 15-17 devices
target_link_options(bista_native PRIVATE "-Wl,-z,max-page-size=16384")

target_link_libraries(bista_native PRIVATE
    camera2ndk
    mediandk
    android
    vulkan
    log
)
