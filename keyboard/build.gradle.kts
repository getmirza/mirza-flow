import java.util.Properties

plugins {
    id("com.android.application")
}

// «کیبرد صوتی میرزا»: the light app with only dictation — the keyboard, the bubble, offline dictation and sign-in
// (docs/APP_SPLIT_PLAN_2026-11.md). Everything it does lives in :dictation, shared with the full app.

// The stores that get their own build. Each one will carry only its own store's payment library.
val stores = listOf("bazaar", "myket")

android {
    namespace = "app.getmirza.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.getmirza.keyboard"
        minSdk = 26
        targetSdk = 36
        versionCode = 36
        versionName = "0.3.33"
        // Crash reports: the same GlitchTip project as the full app; reports are filed under this app's package.
        buildConfigField("String", "SENTRY_DSN", "\"${providers.gradleProperty("sentryDsn").getOrElse("")}\"")
        buildConfigField("String", "USAGE_URL", "\"${providers.gradleProperty("usageUrl").getOrElse("")}\"")
        // Usage events go to the keyboard app's own site in Rybbit (keyboardUsageSiteId in gradle.properties),
        // so its numbers never mix with the full app's.
        buildConfigField("String", "USAGE_SITE_ID", "\"${providers.gradleProperty("keyboardUsageSiteId").getOrElse("")}\"")
        // Test builds (-PupdateChannel=beta) update themselves from getmirza.ir/app/beta/keyboard/.
        buildConfigField("String", "UPDATE_CHANNEL", "\"${providers.gradleProperty("updateChannel").getOrElse("stable")}\"")
        // The app updates itself from getmirza.ir (test builds and the site download). The store build turns it off.
        buildConfigField("boolean", "IN_APP_UPDATE", "true")
        // Which store this build is for: "" for the site and test builds; "bazaar" or "myket" for a store build.
        buildConfigField("String", "STORE", "\"\"")
        // Telegram sign-in returns to this App Link host (owner: register the apps in BotFather first). Empty until then:
        // the Telegram button falls back to the browser sign-in. The manifest needs some host, so an unused one stands in.
        val telegramLoginHost = providers.gradleProperty("telegramLoginHost").getOrElse("")
        buildConfigField("String", "TELEGRAM_LOGIN_HOST", "\"$telegramLoginHost\"")
        // English screens (owner, 22 Nov: the Persian keyboard shows Persian only; English offline models stay); -Penglish=true turns them on.
        buildConfigField("boolean", "ENGLISH", providers.gradleProperty("english").getOrElse("false"))
        // Keyboard quality counters (keyboard/QUALITY_TELEMETRY.md): off unless built with -PqualityTelemetry=true.
        buildConfigField("boolean", "QUALITY_TELEMETRY", providers.gradleProperty("qualityTelemetry").getOrElse("false").toBoolean().toString())
        manifestPlaceholders["telegramLoginHost"] = telegramLoginHost.ifEmpty { "unset.invalid" }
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
        // Store builds: one per store (owner, 2026-11-14), so each store's in-app payment is built and checked
        // on its own and no code has to guess the store. The store updates the app, so these builds have no
        // updater, no install permission and never the test channel. Same package name and signing key as the
        // other builds. Build: scripts/build-store-keyboard.sh <bazaar|myket>. Rules: docs/STORE_RELEASE_PLAN_2026-11.md.
        for (store in stores) {
            create(store) {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                if (hasSigning) signingConfig = signingConfigs.getByName("release")
                buildConfigField("boolean", "IN_APP_UPDATE", "false")
                buildConfigField("String", "UPDATE_CHANNEL", "\"stable\"")
                buildConfigField("String", "STORE", "\"$store\"")
                if (store == "myket") {
                    // Myket's public app key comes from ~/.gradle/gradle.properties or -P; never put it in source.
                    val myketRsaKey = providers.gradleProperty("myketRsaKey").getOrElse("")
                    buildConfigField("String", "MYKET_RSA_KEY", "\"$myketRsaKey\"")
                    manifestPlaceholders["marketApplicationId"] = "ir.mservices.market"
                    manifestPlaceholders["marketBindAddress"] = "ir.mservices.market.InAppBillingService.BIND"
                    manifestPlaceholders["marketPermission"] = "ir.mservices.market.BILLING"
                }
            }
        }
    }

    // Each store overlay removes self-update and declares only that store's purchase screen.
    sourceSets {
        // The voice keyboard's own FlowKeyboardService (keeps its keyboard id); not in src/main, which the full keyboard
        // (fullkeyboard/mirza) also compiles with its own FlowKeyboardService.
        getByName("main").java.srcDir("src/voiceOnly/java")
        getByName("myket").manifest.srcFile("src/myket/AndroidManifest.xml")
        getByName("bazaar").manifest.srcFile("src/bazaar/AndroidManifest.xml")
        // Off by default (owner, 21 Nov: install without warnings); -PfloatingButton=true builds the test version with the floating button's permissions, so Google
        // Play Protect has less to warn about. The code stays; FloatingButton.isAvailable() hides its settings.
        if (!providers.gradleProperty("floatingButton").getOrElse("false").toBoolean()) {
            getByName("release").manifest.srcFile("src/noFloating/AndroidManifest.xml")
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
    // Cafe Bazaar's in-app billing, only in the Bazaar build (Bazaar's rule: its build is paid only through Bazaar).
    "bazaarImplementation"("com.github.cafebazaar.Poolakey:poolakey:2.3.0")
    // Myket's consumable in-app billing, only in the Myket build.
    "myketImplementation"("com.github.myketstore:myket-billing-client:1.19")
    testImplementation("junit:junit:4.13.2")
}
