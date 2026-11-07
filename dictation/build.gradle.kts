plugins {
    id("com.android.library")
}

// The dictation shared by both apps (docs/APP_SPLIT_PLAN_2026-11.md): sign-in, the keyboard, the bubble, speech to
// text online and offline, cleanup, recovery of a cut dictation, plain error messages, reports — and the icons, fonts
// and colours they draw with. The full app («میرزا قلم») uses it today; the keyboard app («کیبرد صوتی میرزا») will too.
//
// The code keeps its package (app.getmirza.qalam): Android remembers the chosen keyboard and the bubble's
// accessibility service by their class names, so moving them must not rename them.

android {
    namespace = "app.getmirza.dictation"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("androidx.core:core:1.13.1")
    api("androidx.work:work-runtime:2.10.1")
    api("io.sentry:sentry-android-core:8.61.1")
    // Sign-in opens the Mirza sign-in page in a browser tab.
    api("androidx.browser:browser:1.8.0")
    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
