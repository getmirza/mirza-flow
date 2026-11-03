import java.util.Properties

plugins {
    id("com.android.application")
}

// «کیبرد صوتی میرزا»: the light app with only dictation — the keyboard, the bubble, offline dictation and sign-in
// (docs/APP_SPLIT_PLAN_2026-11.md). Everything it does lives in :dictation, shared with the full app.

android {
    namespace = "app.getmirza.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.getmirza.keyboard"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Crash reports: the same GlitchTip project as the full app; reports are filed under this app's package.
        buildConfigField("String", "SENTRY_DSN", "\"${providers.gradleProperty("sentryDsn").getOrElse("")}\"")
        buildConfigField("String", "USAGE_URL", "\"${providers.gradleProperty("usageUrl").getOrElse("")}\"")
        // Usage events stay off until the keyboard app has its own site in Rybbit (-PkeyboardUsageSiteId=...),
        // so its numbers never mix with the full app's.
        buildConfigField("String", "USAGE_SITE_ID", "\"${providers.gradleProperty("keyboardUsageSiteId").getOrElse("")}\"")
        // Test builds (-PupdateChannel=beta) update themselves from getmirza.ir/app/beta/keyboard/.
        buildConfigField("String", "UPDATE_CHANNEL", "\"${providers.gradleProperty("updateChannel").getOrElse("stable")}\"")
    }

    // The same signing key as the full app (~/.mirza/signing/qalam.properties), so the two apps can later share
    // a sign-in safely (only apps signed with this key can).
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":dictation"))
    testImplementation("junit:junit:4.13.2")
}
