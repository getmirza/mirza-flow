plugins {
    id("com.android.application")
}

android {
    namespace = "ir.getmirza.flow"
    compileSdk = 36

    defaultConfig {
        applicationId = "ir.getmirza.flow"
        minSdk = 26
        targetSdk = 36
        versionCode = 66
        versionName = "0.9.27"
        // Offline model download URL; supply with -PofflineModelUrl=... (empty disables the download).
        buildConfigField("String", "OFFLINE_MODEL_URL", "\"${providers.gradleProperty("offlineModelUrl").getOrElse("")}\"")
    }

    signingConfigs {
        create("release") {
            // Release key password comes from ~/.gradle/gradle.properties (mirzaReleasePassword), never from the repo.
            storeFile = file("mirza-release.jks")
            storePassword = providers.gradleProperty("mirzaReleasePassword").getOrElse("")
            keyAlias = "mirza"
            keyPassword = providers.gradleProperty("mirzaReleasePassword").getOrElse("")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.core:core:1.13.1")

    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
