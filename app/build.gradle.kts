plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "com.dragon.downloader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dragon.downloader"
        minSdk = 24
        targetSdk = 35
        versionCode = 5
        versionName = "1.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    val releaseKeystorePath = System.getenv("DRAGON_KEYSTORE_PATH")
    val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() && file(releaseKeystorePath).isFile

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = System.getenv("DRAGON_KEYSTORE_PASSWORD").orEmpty()
                keyAlias = System.getenv("DRAGON_KEY_ALIAS").orEmpty()
                keyPassword = System.getenv("DRAGON_KEY_PASSWORD").orEmpty()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    applicationVariants.all {
        val variantName = name
        outputs.all {
            val output = this as? com.android.build.gradle.internal.api.BaseVariantOutputImpl
            if (output != null) {
                output.outputFileName = when (variantName) {
                    "release" -> "Dragon-arm64.apk"
                    "debug" -> "Dragon-arm64-debug.apk"
                    else -> "Dragon-arm64-$variantName.apk"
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.11"
        pip {
            // pytubefix >= 10.x declares nodejs-wheel-binaries (no Android arm64 wheel).
            // Install aiohttp's pure-Python runtime deps explicitly, then pytubefix 11.5.0.
            options("--no-deps")
            install("typing_extensions>=4.4")
            install("propcache>=0.2.0")
            install("multidict>=4.5,<8.0")
            install("idna>=2.0")
            install("frozenlist>=1.1.1")
            install("attrs>=17.3.0")
            install("aiohappyeyeballs>=2.5.0")
            install("yarl>=1.25.1,<2.0")
            install("aiosignal>=1.4.0")
            install("aiohttp>=3.12.13")
            install("pytubefix==11.5.0")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.ffmpeg.kit.audio)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
