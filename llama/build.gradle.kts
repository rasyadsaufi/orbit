import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

/**
 * Where llama.cpp's source tree is, in order of preference.
 *
 * ## Why this is a path and not a submodule (yet)
 *
 * The checkout at the other end of this path is the one that was actually
 * probed — the same commit, built with the same NDK and the same CMake, that
 * loaded Qwen3 and generated text on a device. Pointing at it is the strongest
 * form of "reuse the proven thing" available: nothing is re-fetched, nothing
 * re-resolves, and there is no version of llama.cpp in play that has not
 * already been made to work.
 *
 * It should become a git submodule pinned to the same commit once Orbit's
 * repository has commits at all. That is a change of *where the source comes
 * from* and nothing else — the CMake below does not care.
 *
 * ## Why an empty answer is not an error
 *
 * If no path is configured, the native build is skipped entirely and the module
 * produces no `.so`. The app still compiles, still installs and still runs;
 * `OrbitLlama.isSupported()` finds no library and the Offline AI screen says so
 * in the words it already has. A missing local path is somebody's machine not
 * being set up, and that should not stop them opening the project.
 */
val llamaCppDir: File? = run {
    val localFile = rootProject.file("local.properties")
    val fromLocalProperties = if (localFile.exists()) {
        Properties()
            .apply { localFile.inputStream().use { load(it) } }
            .getProperty("orbit.llamaCppDir")
    } else {
        null
    }

    val configured = (
        fromLocalProperties
            ?: project.findProperty("orbit.llamaCppDir") as String?
            ?: System.getenv("ORBIT_LLAMA_CPP_DIR")
        )?.trim()?.takeIf { it.isNotEmpty() }

    val candidate = when {
        configured != null -> File(configured)
        else -> rootProject.file("third_party/llama.cpp")
    }

    // A directory is only believable if it actually holds llama.cpp.
    if (candidate.resolve("CMakeLists.txt").isFile && candidate.resolve("ggml").isDirectory) {
        candidate
    } else {
        logger.warn(
            "Orbit: llama.cpp source not found at ${candidate.absolutePath}. " +
                "The native AI runtime will not be built. " +
                "Set orbit.llamaCppDir in local.properties to enable it.",
        )
        null
    }
}

android {
    namespace = "com.squid.orbit.llama"
    compileSdk = 35

    // The NDK and CMake that built the probe. Pinned rather than "whatever is
    // installed", because a native toolchain is the one dependency where
    // "it worked on my machine" is the entire problem.
    ndkVersion = "29.0.13113456"

    defaultConfig {
        /*
         * 26, the same as the rest of Orbit — deliberately, and this is the
         * whole minSdk answer in one line.
         *
         * The upstream binding declares 33. That number is a maintenance
         * policy, not a technical requirement: its CMakeLists never sets
         * ANDROID_PLATFORM (the toolchain derives it from this very field), its
         * library manifest is empty, and nothing in its Kotlin or its C++
         * touches an API newer than 26. Building the same sources at 26 asks
         * the toolchain for `aarch64-none-linux-android26` instead of `…33`.
         *
         * (An earlier version of this comment claimed 26 was the floor because
         * the JNI declarations are annotated @FastNative. They are not —
         * LlamaBridge drops the annotation deliberately, and the reasons are
         * written down there. Nothing in this module requires 26 specifically;
         * it is 26 because the app is.)
         *
         * Because this module's floor equals the app's, the manifest merger has
         * nothing to complain about and `tools:overrideLibrary` is not needed
         * anywhere. If the native build ever turns out to need something newer,
         * this number and AiCapability.MinimumSdkInt move together and the
         * feature gates itself off below it — the rest of Orbit is untouched.
         */
        minSdk = 26

        ndk {
            // 64-bit only. armeabi-v7a cannot address the model, and no phone
            // that is 32-bit-only has the memory either. x86_64 is here so an
            // emulator can exercise this.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        if (llamaCppDir != null) {
            externalNativeBuild {
                cmake {
                    // Exactly the flags the probe was built with, plus the one
                    // that tells CMake where llama.cpp is. Forward slashes,
                    // because CMake treats a backslash as an escape and a
                    // Windows path would otherwise arrive mangled.
                    arguments += "-DORBIT_LLAMA_SRC=${llamaCppDir.absolutePath.replace('\\', '/')}"

                    arguments += "-DCMAKE_BUILD_TYPE=Release"

                    arguments += "-DBUILD_SHARED_LIBS=ON"
                    arguments += "-DLLAMA_BUILD_APP=OFF"
                    arguments += "-DLLAMA_BUILD_COMMON=ON"
                    arguments += "-DLLAMA_OPENSSL=OFF"

                    arguments += "-DGGML_NATIVE=OFF"
                    arguments += "-DGGML_BACKEND_DL=ON"
                    arguments += "-DGGML_CPU_ALL_VARIANTS=ON"
                    arguments += "-DGGML_LLAMAFILE=OFF"
                }
            }
        }
    }

    if (llamaCppDir != null) {
        externalNativeBuild {
            cmake {
                path("src/main/cpp/CMakeLists.txt")
                version = "3.31.6"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

/*
 * No dependencies at all, and that is worth keeping.
 *
 * This module touches three framework classes — Context, Log and File — and
 * nothing else. No coroutines: the threading rule for llama.cpp is "one thread,
 * always the same one", and that rule is owned by the engine in :app, which
 * already has a dispatcher for it. Two places enforcing the same invariant is
 * how they drift apart.
 */
dependencies {
}
