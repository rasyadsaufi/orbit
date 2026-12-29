package com.squid.orbit.feature.ai.data

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.content.Context
import android.os.Build
import com.squid.orbit.feature.ai.domain.AiCapability
import com.squid.orbit.feature.ai.domain.AiDeviceProfile
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiModels
import com.squid.orbit.feature.ai.domain.AiReadiness
import com.squid.orbit.feature.ai.domain.AiStorage
import com.squid.orbit.feature.ai.domain.LocalAiEngine
import com.squid.orbit.feature.ai.domain.UnavailableAiEngine
import com.squid.orbit.llama.OrbitLlama
import java.io.File

/**
 * Manual dependency wiring for the AI module, mirroring `MoneyGraph`,
 * `GymGraph`, `NotesGraph` and `BackupGraph`.
 *
 * Five feature graphs, five databases. None of them can reach another's data
 * even by accident, which matters more here than anywhere else in the app,
 * because the thing on the other side of this graph is a language model.
 *
 * ## Where the engine is chosen
 *
 * [engine] is the one place that decides whether Orbit has a model runtime, and
 * it decides by looking: is `liborbit-llama.so` actually on this phone's disk.
 *
 * That check is true only when all of three separate things went right — the
 * `:llama` module found llama.cpp's source and built, the device's ABI is one
 * Orbit builds for, and the APK was packaged with `extractNativeLibs`. When any
 * of them did not, the engine is [UnavailableAiEngine] and every screen says so
 * in words it already has. There is no half-working state and no crash on first
 * use: the absence is a value.
 */
object AiGraph {

    @Volatile
    private var repo: AiRepository? = null

    @Volatile
    private var cachedEngine: LocalAiEngine? = null

    fun repository(context: Context): AiRepository {
        val app = context.applicationContext
        return repo ?: synchronized(this) {
            repo ?: build(app).also {
                repo = it
                registerMemoryCallbacks(app, it)
            }
        }
    }

    /**
     * Lets Android ask for the gigabyte back.
     *
     * Registered once, when the repository is first built, rather than from a
     * screen: the model outlives every screen, so the thing that notices memory
     * pressure has to as well. `onTrimMemory` fires when Orbit leaves the
     * foreground and again when the system is short of memory, and a model
     * nobody is looking at is the cheapest thing in the process to give up.
     *
     * Not an Application subclass, because Orbit does not have one and adding
     * one to hold a single callback would put this feature in the manifest.
     */
    private fun registerMemoryCallbacks(app: Context, repository: AiRepository) {
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                repository.onTrimMemory(level, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Required by the interface; onTrimMemory is the one that matters.")
            override fun onLowMemory() {
                repository.requestRelease()
            }
        })
    }

    private fun build(app: Context): AiRepository {
        val store = AiModelStore(File(app.filesDir, AiModelStore.DirectoryName))
        return AiRepository(
            db = AiDatabase.get(app),
            store = store,
            downloader = AiModelDownloader(store, HttpUrlAiDownloadTransport()),
            engine = engine(app),
        )
    }

    /**
     * The inference runtime this build carries on this phone.
     *
     * Creating [LlamaAiEngine] loads nothing and allocates nothing — the native
     * library is not touched until the first `load`, so calling this from a
     * screen is cheap.
     */
    fun engine(context: Context): LocalAiEngine {
        val app = context.applicationContext
        return cachedEngine ?: synchronized(this) {
            cachedEngine ?: buildEngine(app).also { cachedEngine = it }
        }
    }

    private fun buildEngine(app: Context): LocalAiEngine =
        if (OrbitLlama.isSupported(app)) {
            LlamaAiEngine(OrbitLlama.runtime(app))
        } else {
            UnavailableAiEngine
        }

    /**
     * What this device can do, read once per call.
     *
     * The values come from `Build` and `ActivityManager`, and they are read
     * here rather than inside the domain so that every rule in `AiCapability`
     * stays a pure function over plain numbers.
     */
    fun deviceProfile(context: Context): AiDeviceProfile {
        val app = context.applicationContext
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

        val memory = ActivityManager.MemoryInfo().also { activityManager?.getMemoryInfo(it) }

        return AiDeviceProfile(
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            totalRamBytes = memory.totalMem,
            usableStorageBytes = runCatching { app.filesDir.usableSpace }.getOrDefault(0L),
        )
    }

    /** Whether this build and this device could run [spec], together. */
    fun readiness(context: Context, spec: AiModelSpec = AiModels.Default): AiReadiness =
        AiCapability.evaluate(
            profile = deviceProfile(context),
            spec = spec,
            nativeRuntimeAvailable = engine(context).isAvailable,
        )

    /**
     * Free space right now against what a download needs.
     *
     * Asked again at the moment of the tap rather than remembered, and returned
     * as both numbers rather than a verdict, so the screen can say how short it
     * is instead of just that it is short.
     */
    fun storage(context: Context, spec: AiModelSpec = AiModels.Default): AiStorage =
        AiStorage(
            availableBytes = deviceProfile(context).usableStorageBytes,
            requiredBytes = AiCapability.storageRequiredFor(spec),
        )
}
