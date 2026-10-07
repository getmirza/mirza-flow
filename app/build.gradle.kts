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
        versionCode = 2
        versionName = "0.1.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.browser:browser:1.8.0")

    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
