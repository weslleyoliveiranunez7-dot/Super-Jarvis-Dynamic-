plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.jarvis.mobile"
    compileSdk = 35

    // Chave fixa: assim cada APK novo instala POR CIMA do anterior e as memórias não se perdem.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("jarvis-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    defaultConfig {
        val geminiApiKey = System.getenv("GEMINI_API_KEY").orEmpty()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
        // Voz do ElevenLabs: a chave vem do segredo ELEVENLABS_API_KEY (nunca escreva a chave no código)
        val elevenKey = System.getenv("ELEVENLABS_API_KEY").orEmpty()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "ELEVENLABS_API_KEY", "\"$elevenKey\"")
        applicationId = "com.jarvis.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 42
        versionName = "2.0.0"
    }

    buildTypes {
        // Versão "release": sem o peso de depuração, código encolhido e bem mais rápida no A04.
        // Assinada com a mesma chave fixa, então instala por cima da versão anterior.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Só o essencial (sem Material3, sem ferramentas de preview): APK menor e abertura mais rápida.
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    // Olhos do Jarvis: câmera (CameraX) e leitura de QR code (ZXing, pequeno e offline)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.zxing:core:3.5.3")
}
