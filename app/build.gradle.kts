import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
}

// On-device speech recognition (sherpa-onnx). The AAR is ~49 MB, so it is fetched at build time and
// checked against a pinned checksum instead of living in git.
val sherpaVersion = "2.0.1"
val sherpaSha256 = "a8d09d1d32f3eb8520482c6d3d43fae674681c5b050385967c70a3c2c9bf0ee7"
val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile

fun sha256Of(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

val fetchSherpa by tasks.registering {
    outputs.file(sherpaAar)
    doLast {
        if (sherpaAar.isFile && sha256Of(sherpaAar) == sherpaSha256) return@doLast
        sherpaAar.parentFile.mkdirs()
        val part = File(sherpaAar.path + ".part")
        URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar")
            .toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        check(sha256Of(part) == sherpaSha256) { "sherpa-onnx AAR checksum mismatch; refusing to use it" }
        check(part.renameTo(sherpaAar)) { "could not store the sherpa-onnx AAR" }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchSherpa) }

android {
    namespace = "app.getmirza.qalam"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.getmirza.qalam"
        minSdk = 26
        targetSdk = 36
        versionCode = 74
        versionName = "0.9.35"
        // Phones only; x86 images would add ~30 MB of native libraries for no real user.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Offline model download URL; supply with -PofflineModelUrl=... (empty disables the download).
        buildConfigField("String", "OFFLINE_MODEL_URL", "\"${providers.gradleProperty("offlineModelUrl").getOrElse("")}\"")
        // Crash reports go to the self-hosted GlitchTip (project mirza-qalam) via getmirza.ir. Public DSN, not a secret;
        // override with -PsentryDsn=... or pass -PsentryDsn= (empty) to turn reporting off.
        buildConfigField("String", "SENTRY_DSN", "\"${providers.gradleProperty("sentryDsn").getOrElse("")}\"")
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
        release {
            isMinifyEnabled = false
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // Keep native libraries compressed inside the APK: the speech engine's libraries are ~55 MB raw
    // and ~20 MB compressed, and the download size is what users feel.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.core:core:1.13.1")
    // Crash + ANR reporting (Sentry protocol, sent to GlitchTip). Core only: no NDK, replay or screenshots.
    implementation("io.sentry:sentry-android-core:8.61.1")
    // Renders the Markdown the app produces (minutes, summaries) and opens from other apps.
    implementation("io.noties.markwon:core:4.6.2")
    implementation(files(sherpaAar))

    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
