import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.biblevault.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.biblevault.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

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

        // Production Native Ad Unit ID (must be supplied via local.properties, gradle property, or CI env)
        val admobNativeId = (project.findProperty("admobNativeId") as? String)?.trim()
            ?: localProps.getProperty("admobNativeId")?.trim()
            ?: System.getenv("BIBLEVAULT_ADMOB_NATIVE_ID")?.trim()
            ?: ""

        manifestPlaceholders["admobAppId"] = admobAppId
        buildConfigField("String", "ADMOB_APP_ID", "\"$admobAppId\"")
        buildConfigField("String", "ADMOB_BANNER_ID", "\"$admobBannerId\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"$admobInterstitialId\"")
        buildConfigField("String", "ADMOB_NATIVE_ID", "\"$admobNativeId\"")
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

            // Production native & banner IDs default to empty placeholder unless explicitly provided
            val prodNativeId = (project.findProperty("admobNativeId") as? String)?.trim()
                ?: localProps.getProperty("admobNativeId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_NATIVE_ID")?.trim()
                ?: ""
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"$prodNativeId\"")

            val prodBannerId = (project.findProperty("admobBannerId") as? String)?.trim()
                ?: localProps.getProperty("admobBannerId")?.trim()
                ?: System.getenv("BIBLEVAULT_ADMOB_BANNER_ID")?.trim()
                ?: ""
            buildConfigField("String", "ADMOB_BANNER_ID", "\"$prodBannerId\"")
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
            buildConfigField("String", "ADMOB_APP_ID", "\"ca-app-pub-3940256099942544~3347511713\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
        }
        debug {
            buildConfigField("String", "BASE_URL", "\"$configuredDevBackendUrl\"")
            // Debug builds STRICTLY use Google test ad IDs
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/6300978111\"")
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"ca-app-pub-3940256099942544/2247696110\"")
            buildConfigField("String", "ADMOB_APP_ID", "\"ca-app-pub-3940256099942544~3347511713\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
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

    // Google Mobile Ads (AdMob) & Consent (UMP)
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    implementation("com.google.android.ump:user-messaging-platform:3.1.0")

    // Google Play Billing
    implementation("com.android.billingclient:billing-ktx:7.1.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

