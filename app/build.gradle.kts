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
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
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

    // Development Backend URL
    // Configured via devBackendUrl property, or defaults to the dev workstation Wi-Fi LAN IP (10.221.249.233:3000)
    val configuredDevBackendUrl = (project.findProperty("devBackendUrl") as? String)?.trim()
        ?: localProps.getProperty("devBackendUrl")?.trim()
        ?: System.getenv("BIBLEVAULT_DEV_BACKEND_URL")?.trim()
        ?: "http://10.221.249.233:3000/"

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
                "PRODUCTION_BACKEND_URL_NOT_CONFIGURED"
            }
            buildConfigField("String", "BASE_URL", "\"$prodUrl\"")
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("staging") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("String", "BASE_URL", "\"$configuredStagingBackendUrl\"")
        }
        debug {
            buildConfigField("String", "BASE_URL", "\"$configuredDevBackendUrl\"")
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

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

