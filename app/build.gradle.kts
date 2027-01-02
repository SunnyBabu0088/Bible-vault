import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("com.google.gms.google-services")
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.biblevault.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.biblevault.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "1.0.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // AdMob Configuration (Official Google sample IDs by default; override in local.properties or CI/CD)
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) {
                f.inputStream().use { load(it) }
            }
        }
        // AdMob Configuration
        // Note: AdMob App ID uses a tilde '~' (e.g., ca-app-pub-XXXXXXXXXXXXXXXX~XXXXXXXXXX).
        // Ad Unit ID uses a slash '/' (e.g., ca-app-pub-XXXXXXXXXXXXXXXX/YYYYYYYYYY).
        // They must never be confused.
        val defaultProductionAppId = "ca-app-pub-7053398139042366~6733212036"
        val admobAppId = (project.findProperty("admobAppId") as? String)?.trim()
            ?: localProps.getProperty("admobAppId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_APP_ID")?.trim()
            ?: defaultProductionAppId

        if (admobAppId.contains("/") && !admobAppId.contains("~")) {
            throw GradleException(
                "CRITICAL CONFIGURATION ERROR: 'admobAppId' ($admobAppId) is formatted as an Ad Unit ID (contains '/'). " +
                "AdMob App IDs use a tilde '~' (e.g. ca-app-pub-7053398139042366~6733212036), NOT a slash '/'. " +
                "Please configure your valid AdMob App ID in local.properties (admobAppId=...) or CI/CD env (BIBLEVAULT_ADMOB_APP_ID)."
            )
        }

        val admobBannerId = (project.findProperty("admobBannerId") as? String)?.trim()
            ?: localProps.getProperty("admobBannerId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_BANNER_ID")?.trim()
            ?: ""

        // Production Interstitial Ad Unit ID provided by user
        val userProductionInterstitialId = "ca-app-pub-7053398139042366/6644874282"
        val admobInterstitialId = (project.findProperty("admobInterstitialId") as? String)?.trim()
            ?: localProps.getProperty("admobInterstitialId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_INTERSTITIAL_ID")?.trim()
            ?: userProductionInterstitialId

        // Production Native Advanced Ad Unit ID provided by user
        val userProductionNativeId = "ca-app-pub-7053398139042366/7624558628"
        val admobNativeId = (project.findProperty("admobNativeId") as? String)?.trim()
            ?: localProps.getProperty("admobNativeId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_NATIVE_ID")?.trim()
            ?: userProductionNativeId

        val admobRewardedId = (project.findProperty("admobRewardedId") as? String)?.trim()
            ?: localProps.getProperty("admobRewardedId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_REWARDED_ID")?.trim()
            ?: ""

        // Only used by the isolated `ssvTest` build type; empty by default so no live ads can be requested unguarded
        val admobTestDeviceId = (project.findProperty("admobTestDeviceId") as? String)?.trim()
            ?: localProps.getProperty("admobTestDeviceId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_TEST_DEVICE_ID")?.trim()
            ?: ""

        // Central release feature flags:
        // - LIVE_AI_ENABLED=true restores the sparkle Ask AI button & Live AI quota counter in Android
        //   for testing; backend Render LIVE_AI_ENABLED stays false until adult verification is live.
        // - NEW_PURCHASES_ENABLED=false stays paused until Google Play Developer API billing verification is live.
        val liveAiEnabled = ((project.findProperty("liveAiEnabled") as? String)?.trim()
            ?: localProps.getProperty("liveAiEnabled")?.trim()
            ?: System.getenv("BIBLEVAULT_LIVE_AI_ENABLED")?.trim()
            ?: "true").equals("true", ignoreCase = true)
        val newPurchasesEnabled = ((project.findProperty("newPurchasesEnabled") as? String)?.trim()
            ?: localProps.getProperty("newPurchasesEnabled")?.trim()
            ?: System.getenv("BIBLEVAULT_NEW_PURCHASES_ENABLED")?.trim()
            ?: "false").equals("true", ignoreCase = true)

        // AgeKey OIDC HTTPS App Link callback (disabled by default until provider registration
        // and verified assetlinks.json domain association are complete).
        val rawAgeKeyHost = (project.findProperty("ageKeyCallbackHost") as? String)?.trim()?.lowercase()
            ?: localProps.getProperty("ageKeyCallbackHost")?.trim()?.lowercase()
            ?: System.getenv("BIBLEVAULT_AGEKEY_CALLBACK_HOST")?.trim()?.lowercase()
            ?: ""
        val validAgeKeyHost = rawAgeKeyHost.takeIf {
            it.isNotEmpty() && Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$").matches(it)
        }
        val ageKeyCallbackUrl = validAgeKeyHost?.let { "https://$it/agekey/callback" } ?: ""

        manifestPlaceholders["admobAppId"] = admobAppId
        manifestPlaceholders["ageKeyCallbackHost"] = validAgeKeyHost ?: "unconfigured.invalid"
        manifestPlaceholders["ageKeyCallbackExported"] = (validAgeKeyHost != null).toString()
        manifestPlaceholders["ageKeyAutoVerify"] = (validAgeKeyHost != null).toString()
        buildConfigField("String", "ADMOB_APP_ID", "\"$admobAppId\"")
        buildConfigField("String", "ADMOB_BANNER_ID", "\"$admobBannerId\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"$admobInterstitialId\"")
        buildConfigField("String", "ADMOB_NATIVE_ID", "\"$admobNativeId\"")
        buildConfigField("String", "ADMOB_REWARDED_ID", "\"$admobRewardedId\"")
        buildConfigField("String", "ADMOB_TEST_DEVICE_ID", "\"\"")
        buildConfigField("String", "AGEKEY_CALLBACK_URL", "\"$ageKeyCallbackUrl\"")
        buildConfigField("boolean", "LIVE_AI_ENABLED", liveAiEnabled.toString())
        buildConfigField("boolean", "NEW_PURCHASES_ENABLED", newPurchasesEnabled.toString())
    }

    val keystorePropertiesFile = rootProject.file("keystore.properties")
    val keystoreProperties = Properties()
    val hasKeystore = keystorePropertiesFile.exists()
    if (hasKeystore) {
        keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
    }

    signingConfigs {
        create("release") {
            if (hasKeystore) {
                val storeFilePath = keystoreProperties.getProperty("storeFile", "biblevault-release.jks")
                storeFile = if (rootProject.file(storeFilePath).exists()) {
                    rootProject.file(storeFilePath)
                } else {
                    file(storeFilePath)
                }
                storePassword = keystoreProperties.getProperty("storePassword", "")
                keyAlias = keystoreProperties.getProperty("keyAlias", "biblevault")
                keyPassword = keystoreProperties.getProperty("keyPassword", "")
            }
        }
    }

    val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) {
            f.inputStream().use { load(it) }
        }
    }

    // Production HTTPS Backend URL
    // Configured via project property (-PprodBackendUrl=...), local.properties (prodBackendUrl=...), or env var
    val configuredProdBackendUrl = (project.findProperty("prodBackendUrl") as? String)?.trim()
        ?: localProps.getProperty("prodBackendUrl")?.trim()
        ?: System.getenv("BIBLEVAULT_PROD_BACKEND_URL")?.trim()
        ?: "https://bible-vault.onrender.com/"

    // Development Backend URL
    // Configured via devBackendUrl property, or defaults to production backend URL
    val configuredDevBackendUrl = (project.findProperty("devBackendUrl") as? String)?.trim()
        ?: localProps.getProperty("devBackendUrl")?.trim()
        ?: System.getenv("BIBLEVAULT_DEV_BACKEND_URL")?.trim()
        ?: "https://bible-vault.onrender.com/"

    // Staging Backend URL
    val configuredStagingBackendUrl = (project.findProperty("stagingBackendUrl") as? String)?.trim()
        ?: localProps.getProperty("stagingBackendUrl")?.trim()
        ?: System.getenv("BIBLEVAULT_STAGING_BACKEND_URL")?.trim()
        ?: "https://staging-api.biblevault.app/"

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val prodUrl = if (!configuredProdBackendUrl.isNullOrEmpty()) {
                configuredProdBackendUrl
            } else {
                "https://bible-vault.onrender.com/"
            }
            buildConfigField("String", "BASE_URL", "\"$prodUrl\"")
            val prodAppId = (project.findProperty("admobAppId") as? String)?.trim()
                ?: localProps.getProperty("admobAppId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_APP_ID")?.trim()
                ?: "ca-app-pub-7053398139042366~6733212036"
            manifestPlaceholders["admobAppId"] = prodAppId
            buildConfigField("String", "ADMOB_APP_ID", "\"$prodAppId\"")

            // Production builds strictly use the verified production interstitial ID
            val prodInterstitialId = (project.findProperty("admobInterstitialId") as? String)?.trim()
                ?: localProps.getProperty("admobInterstitialId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_INTERSTITIAL_ID")?.trim()
                ?: "ca-app-pub-7053398139042366/6644874282"
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"$prodInterstitialId\"")

            // Production native ID strictly defaults to the verified production Native Advanced unit ID
            val prodNativeId = (project.findProperty("admobNativeId") as? String)?.trim()
                ?: localProps.getProperty("admobNativeId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_NATIVE_ID")?.trim()
                ?: "ca-app-pub-7053398139042366/7624558628"
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"$prodNativeId\"")

            val prodBannerId = (project.findProperty("admobBannerId") as? String)?.trim()
                ?: localProps.getProperty("admobBannerId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_BANNER_ID")?.trim()
                ?: ""
            buildConfigField("String", "ADMOB_BANNER_ID", "\"$prodBannerId\"")
            // Production rewarded ID strictly defaults to the verified production Rewarded unit ID
            val prodRewardedId = (project.findProperty("admobRewardedId") as? String)?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: localProps.getProperty("admobRewardedId")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: System.getenv("BIBLEVAULT_ADMOB_REWARDED_ID")?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: "ca-app-pub-7053398139042366/3035696483"
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"$prodRewardedId\"")
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("staging") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("String", "BASE_URL", "\"$configuredStagingBackendUrl\"")
            // Staging builds use Google test ad ID to protect live ad account metrics
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/6300978111\"")
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "ADMOB_APP_ID", "\"ca-app-pub-3940256099942544~3347511713\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
        }
        debug {
            buildConfigField("String", "BASE_URL", "\"$configuredDevBackendUrl\"")
            // Debug builds STRICTLY use Google test ad IDs
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/6300978111\"")
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "ADMOB_APP_ID", "\"ca-app-pub-3940256099942544~3347511713\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
        }
        create("ssvTest") {
            initWith(getByName("debug"))
            matchingFallbacks += listOf("debug")
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            val ssvProdUrl = configuredProdBackendUrl.ifBlank { "https://bible-vault.onrender.com/" }
            buildConfigField("String", "BASE_URL", "\"$ssvProdUrl\"")
            // Isolated SSV test build: uses configured App ID + Rewarded unit ID ONLY when a valid 32-hex
            // SDK test-device ID is supplied via -PadmobTestDeviceId=... / local.properties.
            // All non-rewarded formats remain strictly on Google sample test IDs.
            buildConfigField("String", "ADMOB_APP_ID", "\"ca-app-pub-7053398139042366~6733212036\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-7053398139042366~6733212036"
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"ca-app-pub-7053398139042366/3035696483\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/6300978111\"")
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
            val ssvTestDeviceId = (project.findProperty("admobTestDeviceId") as? String)?.trim()
                ?: localProps.getProperty("admobTestDeviceId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_TEST_DEVICE_ID")?.trim()
                ?: ""
            buildConfigField("String", "ADMOB_TEST_DEVICE_ID", "\"$ssvTestDeviceId\"")
        }
    }

    afterEvaluate {
        tasks.configureEach {
            if (name.equals("assembleRelease", ignoreCase = true) || name.equals("bundleRelease", ignoreCase = true)) {
                doFirst {
                    val prodUrl = (project.findProperty("prodBackendUrl") as? String)?.trim()
                        ?: localProps.getProperty("prodBackendUrl")?.trim()
                        ?: System.getenv("BIBLEVAULT_PROD_BACKEND_URL")?.trim()
                        ?: "https://bible-vault.onrender.com/"
                    if (prodUrl.isBlank() || !prodUrl.startsWith("https://")) {
                        throw GradleException(
                            "CRITICAL: Release build stopped. 'prodBackendUrl' must be an HTTPS URL. " +
                            "Set 'prodBackendUrl=https://bible-vault.onrender.com/' in local.properties."
                        )
                    }
                    val lowerProd = prodUrl.lowercase()
                    val forbiddenHost = listOf("localhost", "127.0.0.1", "10.0.2.2", "192.168.", ".local")
                        .any { lowerProd.contains(it) } ||
                        Regex("^https://10\\.\\d+\\.").containsMatchIn(lowerProd)
                    if (forbiddenHost) {
                        throw GradleException(
                            "CRITICAL: Release build stopped. 'prodBackendUrl' ($prodUrl) must NEVER point to localhost, loopback, emulator, or LAN IP."
                        )
                    }
                }
            }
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
    // composeOptions block removed — org.jetbrains.kotlin.plugin.compose
    // handles the Compose compiler automatically for Kotlin 2.0+
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.datastore:datastore-preferences:1.0.0")
    
    // Hilt
    implementation("com.google.dagger:hilt-android:2.48.1")
    ksp("com.google.dagger:hilt-android-compiler:2.48.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Room
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Retrofit + OkHttp
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Coil
    implementation("io.coil-kt:coil-compose:2.5.0")
    
    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:32.7.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Android Credential Manager + Google ID (for Google Sign-In with Firebase Auth)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Google Mobile Ads (AdMob) & Consent (UMP)
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    implementation("com.google.android.ump:user-messaging-platform:3.1.0")

    // AndroidX Custom Tabs (used for AgeKey OIDC flow — never WebView)
    implementation("androidx.browser:browser:1.8.0")

    // Google Play Billing (v8+ required for Google Play submissions)
    implementation("com.android.billingclient:billing-ktx:8.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

