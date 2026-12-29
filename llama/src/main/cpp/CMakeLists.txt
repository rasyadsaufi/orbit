# Orbit's llama.cpp build.
#
# Adapted from the upstream Android example that was probed successfully
# (examples/llama.android/lib/src/main/cpp/CMakeLists.txt). Two differences,
# both deliberate:
#
#  1. The llama.cpp source directory arrives as ORBIT_LLAMA_SRC from Gradle
#     instead of being a fixed "six directories up" relative path, because this
#     file does not live inside the llama.cpp tree.
#
#  2. Nothing else. The ABI switch, the compile definitions, the include
#     directories and the link libraries are the upstream ones, because those
#     are the parts that were proven to build and run.

cmake_minimum_required(VERSION 3.31.6)

project("orbit-llama" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED true)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)

set(CMAKE_C_FLAGS   "${CMAKE_C_FLAGS}"   CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS}" CACHE STRING "" FORCE)

if(NOT DEFINED ORBIT_LLAMA_SRC)
    message(FATAL_ERROR
        "ORBIT_LLAMA_SRC is not set. Gradle passes it from orbit.llamaCppDir in "
        "local.properties; if you are here, that path was not found.")
endif()

if(NOT EXISTS "${ORBIT_LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR
        "ORBIT_LLAMA_SRC=${ORBIT_LLAMA_SRC} does not look like a llama.cpp checkout.")
endif()

message(STATUS "Orbit: building llama.cpp from ${ORBIT_LLAMA_SRC}")

# --------------------------------------------------------------------------
# Per-ABI backend selection, exactly as upstream does it.
#
# These are CPU-feature choices, not OS-version choices: KleidiAI is ARM
# assembly and OpenMP is the NDK's own libomp. Neither has anything to say
# about the Android API level, which is why building this at 26 rather than 33
# is a Gradle question and not a C++ one.
# --------------------------------------------------------------------------
if(DEFINED ANDROID_ABI)
    message(STATUS "Orbit: detected Android ABI: ${ANDROID_ABI}")
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_SYSTEM_ARCH "ARM")
        set(GGML_CPU_KLEIDIAI ON)

        # ------------------------------------------------------------------
        # OpenMP is off, and this is not a default — it is a measurement.
        #
        # ggml's CPU threading can use OpenMP. On Android arm64, CMake's
        # find_package resolves that to the NDK's **shared** runtime, and puts
        # it on the link line as an absolute path:
        #
        #   LINK_LIBRARIES = ... D:/sdk/ndk/29.0.13113456/toolchains/llvm/
        #                        prebuilt/windows-x86_64/lib/clang/20/lib/
        #                        linux/aarch64/libomp.so ...
        #
        # That file lives inside the NDK, not in this build's output, so AGP
        # never packages it. The build succeeds and the app dies the first time
        # ggml dlopens a CPU backend:
        #
        #   dlopen failed: library "libomp.so" not found
        #
        # A runtime failure, on a phone, from a clean compile.
        #
        # ## Why the previous guard did not work
        #
        # It looked for a static `libomp.a` in the NDK, found one, set
        # GGML_OPENMP ON and added `-static-openmp`. Both halves happened — the
        # flag is in LINK_FLAGS and the shared library is in LINK_LIBRARIES, in
        # the same generated ninja file. `-static-openmp` is a *driver* flag
        # that changes how `-fopenmp` is expanded; it does not override a
        # library CMake has already resolved to an explicit path. The explicit
        # path wins, and the guard silently bought nothing.
        #
        # Read out of the generated `build.ninja` rather than reasoned about,
        # which is the only reason it was caught before a device found it.
        #
        # ## Why off rather than fixed
        #
        # ggml falls back to its own pthread threadpool, which is what most
        # Android builds of llama.cpp use. Pointing `OpenMP_omp_LIBRARY` at the
        # `.a` would also work in principle, but it is a change to how a
        # dependency resolves its own dependency, and nothing here can test it
        # — whereas "no OpenMP" is a path ggml supports outright and the
        # x86_64 side has been running all along.
        # ------------------------------------------------------------------
        set(GGML_OPENMP OFF)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_SYSTEM_ARCH "x86")
        set(GGML_CPU_KLEIDIAI OFF)
        set(GGML_OPENMP OFF)
    else()
        message(FATAL_ERROR "Orbit: unsupported ABI: ${ANDROID_ABI}")
    endif()
endif()

# --------------------------------------------------------------------------
# Drop DWARF at link time.
#
# ## The measurement
#
# The x86_64 debug APK carried 184 MB of native libraries, of which about
# 158 MB was debug information. `libllama-common.so` alone was 73 MB — it is
# 4.5 MB of code and everything else was `.debug_info`, `.debug_str` and
# `.debug_line`. That is what an APK looks like when nothing strips it.
#
# ## Why nothing stripped it
#
# AGP has a `stripDebug<Variant>Symbols` task and it ran. Its output was
# byte-for-byte identical to the raw CMake output — same size, same bytes. AGP
# 8.7.3 locates the NDK's strip tool by a path layout, and with NDK
# 29.0.13113456 it does not find one; it then copies the library through
# unchanged. The failure is a warning in the build log and nothing else, which
# is why a 79 MB debug APK looked ordinary for weeks.
#
# Rather than move AGP or the NDK — both load-bearing, both proven together —
# the link step is told to emit no debug sections in the first place. Then
# there is nothing for a strip tool to fail to remove.
#
# ## Why --strip-debug and not -s
#
# `--strip-debug` removes `.debug_*` and leaves `.symtab`: 184 MB becomes
# 30 MB. `--strip-all` additionally removes `.symtab` and reaches 26 MB. The
# four megabytes buy `ndk-stack` being able to name a function in a native
# crash, which on a binding this new is worth more than four megabytes.
#
# Neither touches `.dynsym`, which is the one that matters for correctness:
# JNI resolves `Java_com_squid_orbit_llama_*` through it, and ggml `dlopen`s
# its CPU backends and looks up `ggml_backend_*` through it. Both were checked
# with `nm -D` on stripped copies — ten JNI entry points and fourteen ggml
# exports survive either level.
#
# Placed before add_subdirectory because add_link_options applies to targets
# created after it, and everything below is created after it.
# --------------------------------------------------------------------------
option(ORBIT_STRIP_NATIVE_DEBUG
       "Link native libraries without DWARF debug sections" ON)

if(ORBIT_STRIP_NATIVE_DEBUG)
    add_link_options(-Wl,--strip-debug)
    message(STATUS "Orbit: linking without debug sections")
else()
    message(STATUS "Orbit: keeping debug sections - expect a very large APK")
endif()

add_subdirectory(${ORBIT_LLAMA_SRC} build-llama)

add_library(${CMAKE_PROJECT_NAME} SHARED
        orbit_llama.cpp)

target_compile_definitions(${CMAKE_PROJECT_NAME} PRIVATE
        GGML_SYSTEM_ARCH=${GGML_SYSTEM_ARCH}
        GGML_CPU_KLEIDIAI=$<BOOL:${GGML_CPU_KLEIDIAI}>
        GGML_OPENMP=$<BOOL:${GGML_OPENMP}>
)

target_include_directories(${CMAKE_PROJECT_NAME} PRIVATE
        ${ORBIT_LLAMA_SRC}
        ${ORBIT_LLAMA_SRC}/common
        ${ORBIT_LLAMA_SRC}/include
        ${ORBIT_LLAMA_SRC}/ggml/include
        ${ORBIT_LLAMA_SRC}/ggml/src)

target_link_libraries(${CMAKE_PROJECT_NAME}
        llama
        llama-common
        android
        log)
