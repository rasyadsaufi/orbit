package com.squid.orbit.llama

import android.content.Context
import android.os.Build
import java.io.File

/**
 * The module's entire public surface.
 *
 * Two questions and one object: can this build run a model here, and if so give
 * me the one runtime there is.
 */
object OrbitLlama {

    /** The `.so` CMake produces. Must match `project("orbit-llama")`. */
    const val LibraryName: String = "orbit-llama"

    /** The ABIs the native build is configured for. Keep in step with `abiFilters`. */
    val SupportedAbis: List<String> = listOf("arm64-v8a", "x86_64")

    @Volatile
    private var runtime: LlamaRuntime? = null

    /**
     * Whether the native runtime is actually present for this device.
     *
     * A file check, not a load. `System.loadLibrary` would answer the same
     * question by doing the work — resolving the library, mapping it, running
     * its initialisers — which is far too much for a screen that only wants to
     * decide what to put on a card. This looks for the file and returns.
     *
     * It is false in three quite different situations, and all three are real:
     *
     *  - the module was built without `orbit.llamaCppDir` set, so no `.so`
     *    exists at all;
     *  - the app was installed on a phone whose ABI Orbit does not build for;
     *  - the app was packaged without `android:extractNativeLibs="true"`, so
     *    the libraries are inside the APK rather than on disk — in which case
     *    the backend loading would fail later anyway, and failing here is both
     *    earlier and quieter.
     */
    fun isSupported(context: Context): Boolean = libraryFile(context)?.isFile == true

    /** Where the `.so` would be, or null when this device's ABI is not one Orbit builds. */
    fun libraryFile(context: Context): File? {
        val dir = context.applicationContext.applicationInfo.nativeLibraryDir
        if (dir.isNullOrBlank()) return null
        if (Build.SUPPORTED_ABIS.orEmpty().none { it in SupportedAbis }) return null
        return File(dir, "lib$LibraryName.so")
    }

    /**
     * The one runtime for this process.
     *
     * A singleton because llama.cpp's state is C++ globals: a second runtime
     * would not be a second model, it would be two objects disagreeing about
     * one. Creating it allocates nothing and loads nothing — the native library
     * is not touched until the first `load`.
     */
    fun runtime(context: Context): LlamaRuntime {
        val app = context.applicationContext
        return runtime ?: synchronized(this) {
            runtime ?: LlamaRuntime(app.applicationInfo.nativeLibraryDir.orEmpty())
                .also { runtime = it }
        }
    }
}
