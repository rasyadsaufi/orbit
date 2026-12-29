import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * Where the OAuth client id comes from, in order of preference.
 *
 * `local.properties` first because it is already git-ignored in every Android
 * project, so it is the one file a person can put a machine-specific value in
 * without thinking about it. Then a Gradle property, which covers
 * `~/.gradle/gradle.properties` and `-P` on the command line. Then an
 * environment variable, which is what CI would use.
 *
 * Empty is a valid answer: the app builds and runs, and the backup screen says
 * plainly that this build cannot sign in rather than offering a button that
 * fails.
 */
val googleWebClientId: String = run {
    val localFile = rootProject.file("local.properties")
    val fromLocalProperties = if (localFile.exists()) {
        Properties()
            .apply { localFile.inputStream().use { load(it) } }
            .getProperty("orbit.googleWebClientId")
    } else {
        null
    }

    (
        fromLocalProperties
            ?: project.findProperty("orbit.googleWebClientId") as String?
            ?: System.getenv("ORBIT_GOOGLE_WEB_CLIENT_ID")
        )
        ?.trim()
        .orEmpty()
}

android {
    namespace = "com.squid.orbit"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.squid.orbit"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.3.0"

        vectorDrawables {
            useSupportLibrary = true
        }

        /*
         * The web OAuth client id from the Google Cloud console.
         *
         * A public identifier, not a secret — it ships inside every Android app
         * that uses Google sign-in, and it authorises nothing on its own. It
         * still comes from outside the source tree so that a fork of this repo
         * does not silently sign in against somebody else's project.
         *
         * `local.properties` is read explicitly, because Gradle does not load
         * it the way it loads `gradle.properties` — the Android plugin reads it
         * for `sdk.dir` and nothing else, so `findProperty` alone would never
         * see anything put there and the id would silently stay empty.
         */
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }

        /*
         * Native libraries are stored compressed in the APK and extracted to
         * disk on install, rather than being mapped straight out of the APK.
         *
         * Not a preference — a requirement of how ggml finds its backends.
         * `orbit_llama.cpp`'s init() calls ggml_backend_load_all_from_path()
         * with applicationInfo.nativeLibraryDir, which dlopens the
         * libggml-cpu-*.so variants as real files. With the modern default
         * (useLegacyPackaging = false) those are not files on disk and every
         * backend load fails.
         *
         * The cost is install footprint: the libraries end up stored twice,
         * once compressed in the APK and once extracted. See
         * android:extractNativeLibs in the manifest, which says the same thing
         * to the installer.
         */
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // The llama.cpp JNI binding. The only module Orbit has besides :app, and
    // the only place in the project that touches native code. Everything above
    // it talks to LocalAiEngine, which is ordinary Kotlin.
    implementation(project(":llama"))

    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.navigation.compose)

    // Local-first persistence. One Room database per module, no backend, no sync.
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Google account sign-in and the drive.file authorization. Backups are
    // uploaded with hand-written REST calls over OkHttp — see
    // feature/backup/data/drive — so no Drive client library is pulled in.
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.google.id)
    implementation(libs.play.services.auth)
    implementation(libs.okhttp)

    // Runs automatic backups on the schedule the user picked.
    implementation(libs.androidx.work.runtime)

    // Playback of videos the Notes module has copied into app-private storage.
    // Local files only: nothing here opens a network connection.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    debugImplementation(libs.androidx.compose.ui.tooling)

    // Pure-JVM suites for the domain layers of all three modules.
    testImplementation(libs.junit)
}

