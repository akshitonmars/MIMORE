plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

import java.util.Properties

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun resolveConfigValue(propertyKey: String, envKey: String): String {
    val fromProps = localProperties.getProperty(propertyKey)?.trim().orEmpty()
    val raw = fromProps.ifEmpty { System.getenv(envKey)?.trim().orEmpty() }
    return raw.replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "com.mimore.app"
    compileSdk = 34
    buildToolsVersion = "34.0.0"

    defaultConfig {
        applicationId = "com.mimore.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 10
        versionName = "0.4.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val backendUrl = resolveConfigValue("mimore.backend.url", "MIMORE_BACKEND_URL")
            .ifEmpty { "https://backend-xi-three-47.vercel.app" }
        val neonAuthUrl = resolveConfigValue("neon.auth.url", "NEON_AUTH_URL")
            .ifEmpty { "https://ep-ancient-tooth-bice6f5g.neonauth.c-5.ap-southeast-1.aws.neon.tech/neondb/auth" }
        val googleWebClientId = resolveConfigValue("google.web.client.id", "GOOGLE_WEB_CLIENT_ID")
            .ifEmpty { "127666362228-qo8cfhequjtvph3a35ke8vo27etecb63.apps.googleusercontent.com" }

        buildConfigField(
            "String",
            "MIMORE_BACKEND_URL",
            "\"$backendUrl\"",
        )
        buildConfigField(
            "String",
            "NEON_AUTH_URL",
            "\"$neonAuthUrl\"",
        )
        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            "\"$googleWebClientId\"",
        )
    }

    signingConfigs {
        val ksFile = resolveConfigValue("MIMORE_KEYSTORE_FILE", "MIMORE_KEYSTORE_FILE")
        if (ksFile.isNotEmpty() && file(ksFile).exists()) {
            create("release") {
                storeFile = file(ksFile)
                storePassword = resolveConfigValue("MIMORE_KEYSTORE_PASSWORD", "MIMORE_KEYSTORE_PASSWORD")
                keyAlias = resolveConfigValue("MIMORE_KEY_ALIAS", "MIMORE_KEY_ALIAS")
                keyPassword = resolveConfigValue("MIMORE_KEY_PASSWORD", "MIMORE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.savedstate.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.ui.text.google.fonts)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.documentfile)

    implementation(libs.retrofit.core)
    implementation(libs.retrofit.converter.serialization)
    implementation(libs.okhttp.core)
    implementation(libs.okhttp.logging)
    implementation(libs.onnxruntime.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
