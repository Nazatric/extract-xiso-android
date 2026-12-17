plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Version information lives in one place so the About screen and the APK agree.
val appVersionName = "1.1.0"
val appVersionCode = 2

android {
    namespace = "com.nazatric.extractxiso"
    // Compose 1.13 and friends are built against API 37.1, and AGP 9 spells a
    // minor API level as release(37) { minorApiLevel = 1 }.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.nazatric.extractxiso"
        // Android 8.0 (Oreo) is the floor.  It is the oldest release that
        // carries every platform piece the app leans on without a shim:
        // notification channels and startForegroundService (26), adaptive
        // icons (26), java.nio.file (26), and it is above the 24 that Compose
        // 1.13 and the current AndroidX libraries require.  Anything older
        // would mean keeping parallel code paths for a rounding error of
        // devices, and SAF — the whole storage model here — has been there
        // since 5.0 anyway.
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DXISO_BUILD_TESTS=OFF",
                    "-DXISO_JNI=ON",
                )
                cppFlags += listOf("-fvisibility=hidden", "-fno-exceptions", "-fno-rtti")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            // The engine lives at the repository root, one level above android/.
            // The SDK manager installs this exact CMake; keeping it pinned means
            // a local build and CI use the same generator.
            path = file("../../native/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // CI has no release keystore of its own.  Three signing modes, in order:
    //  1. -PreleaseStoreFile=... (plus store/key password and alias) signs
    //     with the project's real keystore — the workflow decodes it from the
    //     repository secrets and passes the properties through.
    //  2. -PciSigning=debug signs with the throwaway Android debug key so the
    //     artifacts can still be installed for testing.
    //  3. neither: the release APKs come out unsigned.
    val ciSigning = providers.gradleProperty("ciSigning").getOrElse("") == "debug"
    val releaseStoreFile = providers.gradleProperty("releaseStoreFile").getOrElse("")
    val releaseStorePass = providers.gradleProperty("releaseStorePass").getOrElse("")
    val releaseKeyAlias = providers.gradleProperty("releaseKeyAlias").getOrElse("")
    val releaseKeyPass = providers.gradleProperty("releaseKeyPass").getOrElse("")

    // ABI flavours: the default download only carries arm64-v8a, the universal
    // build adds armeabi-v7a and x86_64 for emulators and old devices.
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters.clear(); abiFilters += listOf("arm64-v8a") }
        }
        create("universal") {
            dimension = "abi"
            ndk { abiFilters.clear(); abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        }
    }

    signingConfigs {
        if (releaseStoreFile.isNotEmpty()) {
            create("projectRelease") {
                storeFile = file(releaseStoreFile)
                storePassword = releaseStorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            // -PnoMinify builds the same release variant without R8 or resource
            // shrinking, which is how CI measures what minification saves.
            val minify = !providers.gradleProperty("noMinify").isPresent
            isMinifyEnabled = minify
            isShrinkResources = minify
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = when {
                releaseStoreFile.isNotEmpty() -> signingConfigs.getByName("projectRelease")
                ciSigning -> signingConfigs.getByName("debug")
                else -> null
            }
            ndk {
                debugSymbolLevel = "none"
            }
            packaging {
                jniLibs {
                    useLegacyPackaging = false
                }
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
            // Side-by-side install with the release app: the debug source
            // set carries its own app_name (resValue needs an extra AGP
            // feature flag, a plain source-set resource does not).
            // Debug-only provenance for the telemetry device report; release
            // never carries these fields.
            buildConfigField(
                "String",
                "GIT_SHA",
                "\"${providers.environmentVariable("GITHUB_SHA").getOrElse("dev")}\"",
            )
            buildConfigField(
                "String",
                "BUILD_TIME",
                "\"${System.currentTimeMillis()}\"",
            )
        }
    }

    splits {
        abi {
            isEnable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
            )
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = true
        disable += setOf("GradleDependency", "NewerVersionAvailable")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // SourceInspector/SafPermissions log through android.util.Log; the JVM
        // tests exercise those paths, so unmocked platform methods return
        // defaults instead of throwing "not mocked".
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.useJUnit() }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
