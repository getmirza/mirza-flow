plugins {
    id("com.android.library")
}

// The library's pages and logic, shared by every Mirza app that shows the user's library (owner, 8 Nov: «هم در اپ ضبط
// و هم در اپ ایجنتی جدا»): the file page (player, text with speakers and times, actions), the text reader, the
// libraries (list, create, move), the plain-Persian state words. It knows nothing about recording, scanning or the
// keyboard: the app gives it what it has through [LibraryHost].
//
// It builds on `:dictation` for the sign-in, the account's API and the look (colours, fonts, icons, buttons).

android {
    namespace = "app.getmirza.library"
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
    api(project(":dictation"))
    testImplementation("junit:junit:4.13.2")
    // android.jar stubs org.json on the JVM; use the real one in unit tests.
    testImplementation("org.json:json:20240303")
}
