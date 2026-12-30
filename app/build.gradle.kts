plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zhaoshanhe.xpeng.mqttbridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zhaoshanhe.xpeng.mqttbridge"
        minSdk = 31
        targetSdk = 36
        versionCode = 5
        versionName = "1.0.4"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        buildConfig = false
    }

    signingConfigs {
        create("release") {
            val store = project.findProperty("xpStoreFile")?.toString()
            if (store != null) {
                storeFile = file(store)
                storeType = "PKCS12"
                storePassword = project.findProperty("xpStorePassword")?.toString()
                keyAlias = project.findProperty("xpKeyAlias")?.toString()
                keyPassword = project.findProperty("xpKeyPassword")?.toString()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (project.findProperty("xpStoreFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

dependencies {
    // 仅编译期 API，运行时由 LSPosed 提供；不打进 APK。
    compileOnly("de.robv.android.xposed:api:82")
}
