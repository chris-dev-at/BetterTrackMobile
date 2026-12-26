plugins {
    alias(libs.plugins.android.application)
    // AGP 9 has built-in Kotlin (no kotlin-android plugin needed); only the
    // Kotlin compiler plugins (Compose, serialization) are applied on top.
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    // KSP runs the Room annotation processor (Step 5). Applied after the
    // Android plugin so it picks up AGP 9's built-in Kotlin compilation.
    alias(libs.plugins.ksp)
    // Step 16 — Firebase Cloud Messaging: the google-services plugin reads the
    // already-placed app/google-services.json (project bettertrackapp-c6996) and
    // generates the Firebase config resources the FCM SDK needs at runtime.
    alias(libs.plugins.google.services)
}

android {
    namespace = "at.bettertrack.app"
    // compileSdk 37: androidx.core 1.19 / androidx.lifecycle 2.11 (latest stable)
    // require compiling against API 37. targetSdk stays 36 (runtime behavior
    // unchanged); minSdk stays 28 per project contract.
    compileSdk {
        version = release(37)
    }

    // ── BuildConfig origins & OAuth client (§4) ─────────────────────────────
    // PRODUCTION IS THE DEFAULT, for every build type (owner ruling 2026-08-17:
    // *"make sure the default server is better track normal again since we
    // develop on the main web.bettertrack.at right now and no longer on some dev
    // server"*).
    //
    // Debug used to default to `http://10.0.2.2:3000` (the emulator's host
    // loopback) with gradle.properties overriding it back to production. That
    // made the checked-in default a dev stack and the production target a local
    // file's opinion — so a clone without that property, or a CI job that does
    // not pass one, silently produced an APK pointing at a machine that is not
    // there. The default is now the real backend and the property is what points
    // a build somewhere else, which is the right way round:
    //   ./gradlew … -PbtApiOrigin=http://10.0.2.2:3000 -PbtWebOrigin=http://10.0.2.2:8090
    // Reading via `providers` keeps the configuration cache valid. Declared here
    // (before defaultConfig) so defaultConfig + buildTypes can both use them.
    val apiOriginDebug = providers.gradleProperty("btApiOrigin").getOrElse("https://api.bettertrack.at")
    val webOriginDebug = providers.gradleProperty("btWebOrigin").getOrElse("https://web.bettertrack.at")
    // The "Local dev" preset chip offered by Settings → Server, debug builds only
    // (a release APK must not advertise someone's LAN box).
    //
    // EMPTY by default, on purpose. It used to ship `http://192.168.0.114:*` —
    // a machine and a LAN that no longer exist — so the one-tap "Local dev" chip
    // was a one-tap route to an unreachable server, and anyone who tapped it got
    // an app that could not sign in. A dev pass -PbtDevPresetApiOrigin=… to arm
    // it for their own box; with no value the chip is simply not offered, and
    // typing an address by hand still works exactly as before.
    val devPresetApiOrigin = providers.gradleProperty("btDevPresetApiOrigin").getOrElse("")
    val devPresetWebOrigin = providers.gradleProperty("btDevPresetWebOrigin").getOrElse("")
    // PRODUCT_ORIGIN: the public site serving the legal documents (terms,
    // privacy, impressum, cookies). A THIRD origin on purpose — the platform
    // keeps it separate from the web app's own origin (apps/web/src/lib/
    // runtimeConfig.ts, written per-deployment into config.js by nginx), because
    // the marketing site and the app are routinely different hosts. This default
    // is that file's documented fallback, so an app on a deployment that names
    // no product origin lands exactly where the web app on the same deployment
    // lands. Same value for debug and release: the legal text does not differ by
    // build type. Overridable with -PbtProductOrigin=… for a self-hosted site.
    val productOrigin = providers.gradleProperty("btProductOrigin").getOrElse("https://bettertrack.at")
    // OAUTH_CLIENT_ID: the production-registered first-party PUBLIC client id (§4).
    // A public identifier (not a secret), so it is baked in as the default for
    // BOTH build types; still overridable via -PbtOauthClientId=btc_… .
    val oauthClientId = providers.gradleProperty("btOauthClientId").getOrElse("btc_IbT1mzw_7kBiPHPkGfaE0Q")
    // OAuth redirect URI — must match the client registration EXACTLY (§4). The
    // scheme is also declared as a manifest placeholder for the deep-link filter.
    val oauthRedirectScheme = "bettertrack"
    val oauthRedirectUri = "$oauthRedirectScheme://oauth/callback"

    // CI-aware versioning (Step V, dev update notifier): CI injects
    // -PbtVersionCode=<github.run_number> and -PbtVersionName=0.<run_number> so
    // each rolling build is strictly newer; local Android Studio builds keep the
    // dev defaults (versionCode 1 / "dev") so the notifier fires against CI.
    val btVersionCode = providers.gradleProperty("btVersionCode").map { it.toInt() }.getOrElse(1)
    val btVersionName = providers.gradleProperty("btVersionName").getOrElse("dev")

    // Stable dev signing (owner ask 2026-07-10): sign DEBUG builds with ONE
    // stable key everywhere so Android's in-place "Update" works between any
    // two builds (CI↔CI, local↔CI). Runner-generated debug keystores differ
    // per CI run, which forced uninstall+reinstall on every update.
    // Source of the key, in priority order (never committed — repo is public):
    //   1. env BT_KEYSTORE / BT_KEYSTORE_ALIAS / BT_KEYSTORE_PASS (CI decodes
    //      it from the BT_SIGNING_KEYSTORE_B64 secret into RUNNER_TEMP), or
    //   2. ~/.bettertrack/bt-dev-signing.keystore + signing.env on this Mac
    //      (local Android Studio / builder installs share the CI identity), or
    //   3. fallback: the default debug keystore (previous behavior).
    val btSigning: Triple<File, String, String>? = run {
        val envKs = System.getenv("BT_KEYSTORE")
        if (envKs != null && file(envKs).exists()) {
            val alias = System.getenv("BT_KEYSTORE_ALIAS") ?: "btdev"
            val pass = System.getenv("BT_KEYSTORE_PASS") ?: return@run null
            Triple(file(envKs), alias, pass)
        } else {
            val home = System.getProperty("user.home")
            val ks = File(home, ".bettertrack/bt-dev-signing.keystore")
            val envFile = File(home, ".bettertrack/signing.env")
            if (ks.exists() && envFile.exists()) {
                val kv = envFile.readLines().mapNotNull {
                    val i = it.indexOf('='); if (i > 0) it.substring(0, i) to it.substring(i + 1) else null
                }.toMap()
                val pass = kv["BT_KEYSTORE_PASS"]
                if (pass != null) Triple(ks, kv["BT_KEYSTORE_ALIAS"] ?: "btdev", pass) else null
            } else null
        }
    }
    if (btSigning != null) {
        signingConfigs {
            create("btDev") {
                storeFile = btSigning.first
                storePassword = btSigning.third
                keyAlias = btSigning.second
                keyPassword = btSigning.third
            }
        }
    }

    // ── Play upload key (Step 20, Task B2) ──────────────────────────────────
    // The REAL Play upload keystore + passwords live ONLY in ~/.bettertrack/
    // (repo is public — never committed). When present, they wire the
    // `btPlayUpload` signingConfig used by the PLAY RELEASE variant only (see the
    // `play` flavor below). Absent (e.g. CI, a fresh clone) → the play flavor
    // falls back to the debug key so the build still succeeds; the shippable
    // upload-signed .aab is produced only on the machine that holds the key.
    val playUploadKeystore = File(System.getProperty("user.home"), ".bettertrack/bt-play-upload.keystore")
    val playUploadEnvFile = File(System.getProperty("user.home"), ".bettertrack/play-signing.env")
    val playUploadAvailable = playUploadKeystore.exists() && playUploadEnvFile.exists()
    if (playUploadAvailable) {
        val kv = playUploadEnvFile.readLines().mapNotNull {
            val i = it.indexOf('='); if (i > 0) it.substring(0, i).trim() to it.substring(i + 1).trim() else null
        }.toMap()
        val storePass = kv["BT_PLAY_STORE_PASS"]
        if (storePass != null) {
            signingConfigs {
                create("btPlayUpload") {
                    storeFile = playUploadKeystore
                    storePassword = storePass
                    keyAlias = kv["BT_PLAY_KEY_ALIAS"] ?: "btupload"
                    keyPassword = kv["BT_PLAY_KEY_PASS"] ?: storePass
                    // Play App Signing accepts either scheme; v2 is the modern default.
                    enableV1Signing = true
                    enableV2Signing = true
                }
            }
        }
    }

    defaultConfig {
        applicationId = "at.bettertrack.app"
        minSdk = 28
        targetSdk = 36
        versionCode = btVersionCode
        versionName = btVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        // Deep-link scheme for the OAuth callback intent-filter (see manifest).
        manifestPlaceholders["oauthRedirectScheme"] = oauthRedirectScheme

        // V5 W6 — direct market-data provider adapter (S3/S4 plan §6 risk 6).
        // OFF, and it lives in defaultConfig rather than per-buildType so no
        // flavour or build type can turn it on by accident: there is exactly one
        // place to change, and changing it is an OWNER decision, not a build one.
        // Shipping scraped/unlicensed quotes in a Play-distributed app is a ToS
        // and Data-Safety exposure the app may not take on his behalf; the plan
        // says "do not ship a direct-provider adapter by default" in those words.
        // `DirectProviderMarketDataSource` is scaffolding until he answers.
        buildConfigField("boolean", "DIRECT_PROVIDER_PRICES", "false")

        // Settings → Server (owner ask 2026-08-04): the origin the app talks to
        // is a user-visible setting in the `github` flavor. The DEFAULT here is
        // `false` so a new flavor is fixed-endpoint until it opts in explicitly
        // — `github` sets it true below, `play` restates false for the reader.
        buildConfigField("boolean", "SERVER_SETTING_ENABLED", "false")
        // Notification tracking (beta): collecting other apps' notifications needs
        // notification-listener access and QUERY_ALL_PACKAGES, which Google Play's
        // policy does not allow for this use. OFF here, so a new flavor never
        // offers it by accident; only `github` turns it on, and only
        // app/src/github/AndroidManifest.xml declares its components.
        buildConfigField("boolean", "NOTIFICATION_TRACKING_SUPPORTED", "false")
        buildConfigField("String", "DEV_PRESET_API_ORIGIN", "\"$devPresetApiOrigin\"")
        buildConfigField("String", "DEV_PRESET_WEB_ORIGIN", "\"$devPresetWebOrigin\"")
        // Not per-build-type: see the productOrigin declaration above.
        buildConfigField("String", "PRODUCT_ORIGIN", "\"$productOrigin\"")
    }

    buildTypes {
        debug {
            // Stable dev key when available (see btSigning above) → in-place updates.
            if (btSigning != null) signingConfig = signingConfigs.getByName("btDev")
            buildConfigField("String", "API_ORIGIN", "\"$apiOriginDebug\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$webOriginDebug\"")
            buildConfigField("String", "OAUTH_CLIENT_ID", "\"$oauthClientId\"")
            buildConfigField("String", "OAUTH_REDIRECT_URI", "\"$oauthRedirectUri\"")
        }
        release {
            // Step 19: R8 code shrink/optimize + resource shrinking. Keep rules
            // live in proguard-rules.pro (kept minimal — libraries ship their own
            // consumer rules; we only protect our kotlinx-serialization models +
            // the sync worker). proguard-android-optimize.txt is the optimizing
            // default variant.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Release SIGNING is per-flavor (Step 20): a build-type signingConfig
            // would override the flavor's, so we leave it unset here and let each
            // flavor pick its key — `github` keeps the stable BT dev key / debug
            // fallback (unchanged from before), `play` uses the real upload key.
            buildConfigField("String", "API_ORIGIN", "\"https://api.bettertrack.at\"")
            buildConfigField("String", "WEB_ORIGIN", "\"https://web.bettertrack.at\"")
            buildConfigField("String", "OAUTH_CLIENT_ID", "\"$oauthClientId\"")
            buildConfigField("String", "OAUTH_REDIRECT_URI", "\"$oauthRedirectUri\"")
        }
    }

    // ── Distribution flavors (Step 20, Task B1) ─────────────────────────────
    // Same applicationId for both (no suffix — Firebase/google-services.json and
    // the OAuth client are registered for `at.bettertrack.app`).
    //   • github — today's behavior: the dev update checker + in-app Download &
    //     Install (REQUEST_INSTALL_PACKAGES lives in app/src/github/AndroidManifest).
    //   • play   — NO self-update anything (Play's Device-and-Network-Abuse policy
    //     forbids it): SELF_UPDATE_ENABLED=false hard-gates the checker + all update
    //     UI, and REQUEST_INSTALL_PACKAGES is absent from its manifest.
    // `github` sorts first alphabetically ⇒ it is Android Studio's default variant.
    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE_ENABLED", "true")
            // Settings → Server is a github-flavor feature, debug AND release:
            // the people who install a github APK run it against dev stacks and
            // self-hosted backends, and they must be able to pick one BEFORE
            // signing in. See [ServerOrigins].
            buildConfigField("boolean", "SERVER_SETTING_ENABLED", "true")
            // See the defaultConfig note: its manifest half is github-only too.
            buildConfigField("boolean", "NOTIFICATION_TRACKING_SUPPORTED", "true")
            // Unchanged github signing: stable BT dev key when present, else debug.
            signingConfig = if (btSigning != null) {
                signingConfigs.getByName("btDev")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE_ENABLED", "false")
            // A Play install talks to the official BetterTrack endpoints and
            // nothing else: no Server screen, no login affordance, and any
            // stored override is ignored at read time ([ServerOrigins]).
            buildConfigField("boolean", "SERVER_SETTING_ENABLED", "false")
            buildConfigField("boolean", "NOTIFICATION_TRACKING_SUPPORTED", "false")
            // Play RELEASE is signed with the real upload key when it is available
            // on this machine (~/.bettertrack); otherwise the build still succeeds
            // with the debug key (no shippable .aab is produced without the key).
            signingConfig = if (playUploadAvailable && signingConfigs.findByName("btPlayUpload") != null) {
                signingConfigs.getByName("btPlayUpload")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // JVM unit tests exercise code that calls android.util.Log (e.g. the
        // sync executor's presence-only diagnostics); return defaults instead of
        // throwing "not mocked" so pure-logic tests can run on the JVM.
        unitTests.isReturnDefaultValues = true
    }
}

// Room schema export (`BtDatabase.exportSchema = true`). The JSON per schema
// version is a COMMITTED artifact under app/schemas: it is what makes a
// migration reviewable ("what exactly changed in v12?") and what
// BtDatabaseMigrationTest replays a historical schema from instead of a
// hand-typed reconstruction. Room refuses to export without this location, and
// exporting nowhere is how this project shipped two different physical schemas
// under one `user_version` — twice (see BtDatabase's migration comments).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    // T1 large-screen foundation: `currentWindowAdaptiveInfo()` feeds LocalBtWindow.
    implementation(libs.androidx.material3.adaptive)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Step 4 — login (Custom Tabs) + API client (Retrofit/OkHttp/kotlinx) +
    // Keystore-backed encrypted token storage.
    implementation(libs.androidx.browser)
    implementation(libs.androidx.security.crypto)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    // Logging interceptor referenced from shared network code but only installed
    // when BuildConfig.DEBUG, so it must be a full implementation dependency.
    implementation(libs.okhttp.logging.interceptor)

    // Step 16 — Firebase Cloud Messaging (push client). BoM keeps the FCM
    // artifact version consistent; only the client is wired (register/send are
    // platform-gated — no device-token endpoint yet, see docs/TODO.md).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // Step 17 — app lock: BiometricPrompt (fingerprint/face) + PIN. `fragment`
    // is the FragmentActivity host BiometricPrompt requires; pinned modern so it
    // aligns with lifecycle 2.11 instead of biometric 1.1.0's transitive 1.2.5.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)

    // Step 18 — settings & account management: per-app language switch
    // (AppCompatDelegate locales + autoStoreLocales service) and the offline
    // ZXing QR encoder for 2FA authenticator (TOTP) enrollment.
    implementation(libs.androidx.appcompat)
    implementation(libs.zxing.core)

    // W3 — BTVAULT1 vault crypto (docs/S3S4_STORAGE_PLAN.md §2.2). Bouncy Castle
    // supplies Argon2id (Argon2BytesGenerator, the lightweight API — the JCA
    // provider is never registered), which neither the JDK nor Android ships.
    // Pure Java on purpose: at.bettertrack.app.vault must stay Android-free so
    // the byte-identity conformance suite runs as a plain JVM unit test.
    implementation(libs.bouncycastle.prov)

    // Step 5 — local database (Room) & sync engine core (WorkManager).
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)

    // Home-screen widgets — Jetpack Glance (at.bettertrack.app.widget). A widget
    // is RemoteViews in the launcher's process: no Activity, no BtTheme, no
    // shared composition with the app. The artifact is kept isolated on purpose
    // (see the catalog note) — it neither reads from nor moves the Compose BOM.
    implementation(libs.androidx.glance.appwidget)

    // Paranoid vaults §13 — the QR seed-phrase transfer's receiver leg
    // (at.bettertrack.app.ui.vault.qr). CameraX provides the preview and the
    // ImageAnalysis frame stream; the QR DECODER is `zxing.core` above — the
    // same artifact that encodes the 2FA and transfer codes, which is what makes
    // the encode→decode round trip a plain JVM unit test. ML Kit is deliberately
    // avoided: its scanner model arrives via Play services, and the `github`
    // flavor must build and run without them.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    // Real SQLite on the JVM so BtDatabaseMigrationTest can actually RUN the
    // migration chain against historical schemas and compare the result with
    // what Room's compiler expects. Test-only — never on the app classpath.
    testImplementation(libs.sqlite.jdbc)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.ui.test.junit4)
}
