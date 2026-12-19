plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
    id("com.google.firebase.firebase-perf")
}

android {
    namespace = "com.tgwrist.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        buildConfigField("int", "TG_API_ID", "23575686")
        buildConfigField("String", "TG_API_HASH", "\"cacabd4ddbac435f1ee1da64ada4966e\"")
        applicationId = "com.tgwrist.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 40
        versionName = "4.1.2"
    }

    flavorDimensions += "abi"
    productFlavors {
        create("full") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            }
        }
        create("arm32") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("armeabi-v7a")
            }
        }
        create("arm64") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
        create("x86") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("x86")
            }
        }
        create("x86_64") {
            dimension = "abi"
            ndk {
                abiFilters += listOf("x86_64")
            }
        }
    }

    signingConfigs {
        create("release") {
            keyAlias = System.getenv("ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
            storeFile = file(System.getenv("KEYSTORE_PATH") ?: "keystore.jks")
            storePassword = System.getenv("KEY_STORE_PASSWORD")
        }
    }
    val hasReleaseSigning = !System.getenv("ALIAS").isNullOrBlank() &&
        file(System.getenv("KEYSTORE_PATH") ?: "keystore.jks").exists()
    buildTypes {
        debug {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    useLibrary("wear-sdk")
    androidResources {
        // 仅保留应用已翻译的语言，剔除 Play Services / Firebase / AndroidX 带入的无用多语言资源，显著减小 resources.arsc
        localeFilters += listOf(
            "en", "bg", "de", "es", "fr", "hi", "it", "ja", "ko", "pt", "zh-rCN", "zh-rHK"
        )
    }
    buildTypes.configureEach {
        vcsInfo {
            include = false
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    packaging {
        jniLibs {
            // 对 TDLib / WebRTC / OpenSSL 等重型 .so 启用 APK 压缩存储，大幅减小 APK 体积并加快手表传输安装
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "META-INF/**/LICENSE*",
                "META-INF/**/NOTICE*",
                "/META-INF/*.version",
                "/META-INF/*.kotlin_module",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/version-control-info.textproto",
                "google/**/*.proto",
                "firebase/**/*.proto",
                "*.proto",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
    }
    sourceSets {
        getByName("main") {
            java.directories.add("jni/third_party/webrtc/rtc_base/java/src")
            java.directories.add("jni/third_party/webrtc/modules/audio_device/android/java/src")
            java.directories.add("jni/third_party/webrtc/sdk/android/api")
            java.directories.add("jni/third_party/webrtc/sdk/android/src/java")
            java.directories.add("thirdparty/WebRTC/src/java")

            for (extension in arrayOf(
                "decoder_ffmpeg",
                "decoder_flac",
                "decoder_opus",
                "decoder_vp9"
            )) {
                java.directories.add("thirdparty/androidx-media/libraries/$extension/src/main/java")
            }
        }
    }
}

dependencies {
    implementation(project(":tdlib"))
    implementation(platform(libs.firebase.bom))
    implementation(libs.androidx.ui.text)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    implementation(libs.firebase.perf)
    implementation(libs.play.services.wearable)
    implementation(platform(libs.compose.bom))
    implementation(libs.ui)
    implementation(libs.ui.graphics)
    implementation(libs.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.wear.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.core.splashscreen)
    implementation(libs.tiles)
    implementation(libs.protolayout)
    implementation(libs.protolayout.material3)
    implementation(libs.material.icons.extended)
    //implementation(libs.icons.material.icons.filled.android)
    //implementation(libs.icons.material.icons.outlined.android)
    //implementation(libs.icons.material.icons.rounded.android)
    //implementation(libs.icons.material.icons.sharp.android)
    //implementation(libs.icons.material.icons.twotone.android)
    implementation(libs.guava)
    implementation(libs.tiles.tooling.preview)
    implementation(libs.watchface.complications.data.source.ktx)
    implementation(libs.compose.navigation)
    implementation(libs.gson)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.horologist)
    implementation(libs.androidx.wear.remote.interactions)
    implementation(libs.androidx.ongoing)
    //implementation(libs.zoomable)
    implementation(libs.zoomimage.compose.coil2)
    implementation(libs.accompanist.drawablepainter)
    implementation(libs.androidx.security.crypto)
    implementation(libs.firebase.messaging)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.androidx.media3.common.ktx)
    implementation(libs.lottie.compose)
    implementation(libs.relinker)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.checker.qual)
    implementation(libs.zxing.core)
    androidTestImplementation(libs.ui.test.junit4)
    debugImplementation(libs.ui.tooling)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.ui.test.manifest)
    debugImplementation(libs.tiles.renderer)
    debugImplementation(libs.tiles.tooling)
}
