cmake_minimum_required(VERSION 3.22.1)
project(heif_de265 LANGUAGES C CXX)

include(FetchContent)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Optimize for size in non-Debug builds and keep non-JNI symbols hidden.
if(NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_compile_options(-Os -ffunction-sections -fdata-sections -fvisibility=hidden)
    add_link_options(-Wl,--gc-sections -Wl,--exclude-libs,ALL)
endif()

# Pinned libde265 v1.1.3 (LGPL-3.0-or-later, decoder-only static library, no libheif).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(ENABLE_SDL OFF CACHE BOOL "" FORCE)
set(ENABLE_DECODER ON CACHE BOOL "" FORCE)
set(ENABLE_ENCODER OFF CACHE BOOL "" FORCE)
set(ENABLE_SHERLOCK265 OFF CACHE BOOL "" FORCE)
set(ENABLE_INTERNAL_DEVELOPMENT_TOOLS OFF CACHE BOOL "" FORCE)
set(WITH_FUZZERS OFF CACHE BOOL "" FORCE)
set(ENABLE_SIMD ON CACHE BOOL "" FORCE)

FetchContent_Declare(
    libde265
    URL https://github.com/strukturag/libde265/archive/refs/tags/v1.1.3.tar.gz
    URL_HASH SHA256=189baa08fd6d2dd34db099de411bd6b2e6bd5eb88e81236a3d0fa3826b9715c4
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
FetchContent_MakeAvailable(libde265)

add_library(heif_de265 SHARED heif_de265_jni.cpp)
target_include_directories(heif_de265 PRIVATE
    "${libde265_SOURCE_DIR}"
    "${libde265_BINARY_DIR}"
)
target_link_libraries(heif_de265 PRIVATE de265)
if(NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_link_options(heif_de265 PRIVATE -Wl,-s)
endif()
