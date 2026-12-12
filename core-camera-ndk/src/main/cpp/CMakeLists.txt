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

set(GEN_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${GEN_DIR}")

function(bista_compile_shader SHADER_FILE SHADER_OUT_NAME SYMBOL_NAME OUT_HDR_VAR)
    set(SRC "${CMAKE_CURRENT_SOURCE_DIR}/shaders/${SHADER_FILE}")
    set(SPV "${GEN_DIR}/${SHADER_OUT_NAME}.spv")
    set(HDR "${GEN_DIR}/${SHADER_OUT_NAME}_spv.h")

    add_custom_command(
        OUTPUT "${SPV}"
        COMMAND "${GLSLC_EXECUTABLE}" --target-env=vulkan1.3 -O "${SRC}" -o "${SPV}"
        DEPENDS "${SRC}"
        COMMENT "Compiling ${SHADER_FILE} to Vulkan 1.3 SPIR-V"
    )

    add_custom_command(
        OUTPUT "${HDR}"
        COMMAND "${CMAKE_COMMAND}"
            -DINPUT=${SPV}
            -DOUTPUT=${HDR}
            -DSYMBOL=${SYMBOL_NAME}
            -P "${CMAKE_CURRENT_SOURCE_DIR}/bin2header.cmake"
        DEPENDS "${SPV}" "${CMAKE_CURRENT_SOURCE_DIR}/bin2header.cmake"
        COMMENT "Embedding SPIR-V bytecode into ${SHADER_OUT_NAME}_spv.h"
    )
    set(${OUT_HDR_VAR} "${HDR}" PARENT_SCOPE)
endfunction()

bista_compile_shader("bista_isp_bench.comp" "bista_isp_bench"    "kBistaIspBenchSpv"    SHADER_BENCH_HDR)
bista_compile_shader("bista_isp_yuv.comp"   "bista_isp_yuv"      "kBistaIspYuvSpv"      SHADER_YUV_HDR)
bista_compile_shader("bista_isp_raw.comp"   "bista_isp_raw"      "kBistaIspRawSpv"      SHADER_RAW_HDR)
bista_compile_shader("bista_present.vert"   "bista_present_vert" "kBistaPresentVertSpv" SHADER_PRES_VERT_HDR)
bista_compile_shader("bista_present.frag"   "bista_present_frag" "kBistaPresentFragSpv" SHADER_PRES_FRAG_HDR)

add_library(bista_native SHARED
    bista_jni.cpp
    bista_camera_ndk.cpp
    bista_vulkan_lab.cpp
    bista_storage_adpf.cpp
    bista_imu_sync.cpp
    bista_hypergimbal.cpp
    bista_egl_presenter.cpp
    bista_vulkan_engine.cpp
    "${SHADER_BENCH_HDR}"
    "${SHADER_YUV_HDR}"
    "${SHADER_RAW_HDR}"
    "${SHADER_PRES_VERT_HDR}"
    "${SHADER_PRES_FRAG_HDR}"
)

target_include_directories(bista_native PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${GEN_DIR}"
)

target_compile_definitions(bista_native PRIVATE
    VK_USE_PLATFORM_ANDROID_KHR=1
    EGL_EGLEXT_PROTOTYPES=1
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
    EGL
    GLESv3
    log
)
