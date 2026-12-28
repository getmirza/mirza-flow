import java.util.Properties

plugins {
    id("com.android.application")
}

// The on-device speech engine is NOT part of the APK: it is downloaded on demand (see EnginePack.kt and
// scripts/build-engine-pack.sh), so the app stays small.

// Two things stay on test builds (-PupdateChannel=beta) until they may go to everyone:
// the offline engine tinyasr is GPL-3.0, so a public APK with it means offering this app's source (owner's decision);
// Telegram's in-app sign-in has not yet been seen to finish with a real account.
val testBuild = providers.gradleProperty("updateChannel").getOrNull() == "beta"

android {
    testOptions { unitTests { isIncludeAndroidResources = true } }
    namespace = "app.getmirza.qalam"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.getmirza.qalam"
        minSdk = 26
        targetSdk = 36
        versionCode = 174
        versionName = "0.33.0"
        // Offline model download URL; supply with -PofflineModelUrl=... (empty disables the download).
        buildConfigField("String", "OFFLINE_MODEL_URL", "\"${providers.gradleProperty("offlineModelUrl").getOrElse("")}\"")
        // Crash reports go to the self-hosted GlitchTip (project mirza-qalam) via getmirza.ir. Public DSN, not a secret;
        // override with -PsentryDsn=... or pass -PsentryDsn= (empty) to turn reporting off.
        buildConfigField("String", "SENTRY_DSN", "\"${providers.gradleProperty("sentryDsn").getOrElse("")}\"")
        // Usage events go to the self-hosted Rybbit (a "site" of its own for the app), through getmirza.ir like the
        // crash reports. Empty turns them off.
        buildConfigField("String", "USAGE_URL", "\"${providers.gradleProperty("usageUrl").getOrElse("")}\"")
        // Which releases the in-app update looks at: "stable" (everyone) or "beta" (test builds; -PupdateChannel=beta),
        // which also sees getmirza.ir/app/beta/. See AppUpdater.
        buildConfigField("String", "UPDATE_CHANNEL", "\"${providers.gradleProperty("updateChannel").getOrElse("stable")}\"")
        // Mirza's agent for «بپرس»: test builds only for now (-PagentUrl=...). Empty keeps the old page.
        buildConfigField("String", "AGENT_URL", "\"${providers.gradleProperty("agentUrl").getOrElse("")}\"")
        buildConfigField("String", "USAGE_SITE_ID", "\"${providers.gradleProperty("usageSiteId").getOrElse("")}\"")
        // Telegram sign-in returns to this App Link host, the one BotFather gave this app (Native Login, bound to the release
        // signing key). -PtelegramLoginHost= (empty) falls back to the browser sign-in.
        buildConfigField("boolean", "TINY_ASR", testBuild.toString())
        val telegramLoginHost = providers.gradleProperty("telegramLoginHost").getOrElse(if (testBuild) "app1565839419-login.tg.dev" else "")
        buildConfigField("String", "TELEGRAM_LOGIN_HOST", "\"$telegramLoginHost\"")
        manifestPlaceholders["telegramLoginHost"] = telegramLoginHost.ifEmpty { "unset.invalid" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The document scanner's engine (LiteRT) is native code. Ship it for real phones only:
        // 64-bit and older 32-bit ARM. The debug build adds the emulator's type below.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Keep native code compressed inside the APK: a smaller download, unpacked once at install.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            if (!testBuild) excludes += "**/libqalam_tinyasr.so"
            // Photo reading without internet (ONNX Runtime) is for 64-bit phones only, to keep the download small.
            excludes += "lib/armeabi-v7a/libonnxruntime*.so"
        }
    }

    // Release signing secrets live outside the repo: ~/.mirza/signing/qalam.properties
    // (storeFile, storePassword, keyAlias, keyPassword), or the file named by
    // MIRZA_SIGNING_PROPERTIES. Without it the release build is left unsigned.
    val signing = Properties().apply {
        val path = System.getenv("MIRZA_SIGNING_PROPERTIES")
            ?: "${System.getProperty("user.home")}/.mirza/signing/qalam.properties"
        file(path).takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
    val hasSigning = signing.getProperty("storeFile") != null

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += "x86_64" } // the test emulator on uln
        }
        release {
            isMinifyEnabled = false
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Sign-in, dictation, the keyboard and the bubble, shared with the keyboard app (docs/APP_SPLIT_PLAN_2026-11.md).
    implementation(project(":dictation"))
    // The library's pages and logic, shared with the agent app (docs/LIBRARY_EXPERIENCE_DEFINITION_2026-11.md).
    implementation(project(":library"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.core:core:1.13.1")
    // Android's job scheduler: a recording's text survives a closed app, a restart and a lost connection.
    implementation("androidx.work:work-runtime:2.10.1")
    // Crash + ANR reporting (Sentry protocol, sent to GlitchTip). Core only: no NDK, replay or screenshots.
    implementation("io.sentry:sentry-android-core:8.61.1")
    // Renders the Markdown the app produces (minutes, summaries) and opens from other apps.
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    // Document scanner: runs the page-corner model on the phone (Google's small on-device engine).
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    // Reads the text of photos and PDFs on the phone (BinaOcr), for the free offline mode.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.29.0")
    // The scanner's camera (preview, live frames, photo); handles the many phone-specific camera quirks.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    testImplementation("junit:junit:4.13.2")
    // Real Android text layout on the JVM, for the export layout test.
    testImplementation("org.robolectric:robolectric:4.16")
    // The same engine for the desktop, so the OCR can be checked against the reference code (OcrParityTest).
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.29.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
