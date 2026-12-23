plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "bot.openbot.nativeapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.ichiro786.openbotnative"
        resValue("string", "platform_package", "io.github.ichiro786.openbotnative")
        minSdk = 26
        targetSdk = 36
        // Workflow numbers restart in the standalone repository. Stay above prior debug APKs.
        versionCode = providers.gradleProperty("openbotNativeVersionCode").orNull?.toInt()
            ?: (10114 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0))
        versionName = "1.3.0-rc21"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Push (FCM) is opt-in: a build given its Firebase app's public identifiers registers for pushes; one without
        // them has no push and keeps the in-app notices. Gradle properties first, then the environment.
        fun fcm(name: String, env: String) = (providers.gradleProperty(name).orNull ?: System.getenv(env)).orEmpty().replace("\"", "")
        buildConfigField("String", "FCM_APP_ID", "\"${fcm("openbotNativeFcmAppId", "OPENBOT_NATIVE_FCM_APP_ID")}\"")
        buildConfigField("String", "FCM_API_KEY", "\"${fcm("openbotNativeFcmApiKey", "OPENBOT_NATIVE_FCM_API_KEY")}\"")
        buildConfigField("String", "FCM_PROJECT_ID", "\"${fcm("openbotNativeFcmProjectId", "OPENBOT_NATIVE_FCM_PROJECT_ID")}\"")
        buildConfigField("String", "FCM_SENDER_ID", "\"${fcm("openbotNativeFcmSenderId", "OPENBOT_NATIVE_FCM_SENDER_ID")}\"")
    }

    signingConfigs {
        /**
         * Debug builds share one committed key so each CI APK installs over the last one. It is public on purpose and
         * signs only the `.debug` application id; release builds never use it.
         */
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        /**
         * The release key comes only from the environment (or Gradle properties) of the machine that builds: CI
         * decodes it from repository secrets. No key is committed; without one the release APK is left unsigned.
         */
        val keystore = (providers.gradleProperty("openbotNativeKeystore").orNull ?: System.getenv("OPENBOT_NATIVE_ANDROID_KEYSTORE"))?.takeIf { it.isNotBlank() }
        if (keystore != null) create("release") {
            fun secret(name: String, env: String) = providers.gradleProperty(name).orNull ?: System.getenv(env)
                ?: error("$env is needed with OPENBOT_NATIVE_ANDROID_KEYSTORE")
            storeFile = file(keystore)
            storePassword = secret("openbotNativeKeystorePassword", "OPENBOT_NATIVE_ANDROID_KEYSTORE_PASSWORD")
            keyAlias = secret("openbotNativeKeyAlias", "OPENBOT_NATIVE_ANDROID_KEY_ALIAS")
            keyPassword = secret("openbotNativeKeyPassword", "OPENBOT_NATIVE_ANDROID_KEY_PASSWORD")
            enableV1Signing = false
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            resValue("string", "platform_package", "io.github.ichiro786.openbotnative.debug")
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            // One architecture per release APK (no universal confusion): CI builds arm64-v8a and armeabi-v7a
            // separately with -PopenbotNativeReleaseAbi=<abi>. Defaults to arm64-v8a for local/Play builds.
            val releaseAbi = providers.gradleProperty("openbotNativeReleaseAbi").orNull ?: "arm64-v8a"
            require(releaseAbi in setOf("arm64-v8a", "armeabi-v7a")) { "openbotNativeReleaseAbi must be arm64-v8a or armeabi-v7a" }
            ndk { abiFilters += setOf(releaseAbi) }
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
        /**
         * What the Macrobenchmark (`:benchmark`) measures: release code (R8, not debuggable, baseline profile applied),
         * signed with the public debug key so it installs, under its own id so it never replaces the app in use.
         * Debuggable builds run interpreted and JIT-only, so their frame timings aren't representative.
         */
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".benchmark"
            resValue("string", "platform_package", "io.github.ichiro786.openbotnative.benchmark")
            versionNameSuffix = "-benchmark"
            matchingFallbacks += listOf("release")
        }
        create("profile") {
            initWith(getByName("benchmark"))
            isShrinkResources = false
            isMinifyEnabled = false
            matchingFallbacks += listOf("release")
        }
    }

    sourceSets.getByName("profile").manifest.srcFile("src/benchmark/AndroidManifest.xml")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    packaging {
        resources.excludes += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/{AL2.0,LGPL2.1}",
            // Only Bouncy Castle's X25519 is used (Codec.kt); its post-quantum tables and message bundles never load.
            "org/bouncycastle/**/*.properties", "org/bouncycastle/**/*.bin",
            "META-INF/*.version", "META-INF/**/*.kotlin_module", "kotlin/*.kotlin_builtins", "kotlin/**/*.kotlin_builtins", "DebugProbesKt.bin",
        )
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = true
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // -Pchatcost prints ChatOpenCostTest's timings (see that test).
        unitTests.all { if (project.hasProperty("chatcost")) it.systemProperty("chatcost", "1") }
        animationsDisabled = !providers.gradleProperty("testMotion").isPresent
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_stability.conf"))
    // ./gradlew :app:assembleRelease -PcomposeReports writes stability reports to app/build/compose_compiler.
    if (project.hasProperty("composeReports")) {
        reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
        metricsDestination.set(layout.buildDirectory.dir("compose_compiler"))
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.ui.text.ExperimentalTextApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

val compose = "1.9.0"

dependencies {
    implementation(project(":protocol"))
    implementation("io.github.webrtc-sdk:android:150.7871.10")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-process:2.9.2")
    implementation("androidx.navigation:navigation-compose:2.9.3")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    // Installs src/main/baseline-prof.txt (plus Compose's own library profiles) on sideloaded APKs, which Play would otherwise do.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.google.firebase:firebase-messaging:24.1.1")

    implementation("androidx.compose.ui:ui:$compose")
    implementation("androidx.compose.ui:ui-graphics:$compose")
    implementation("androidx.compose.foundation:foundation:$compose")
    implementation("androidx.compose.animation:animation:$compose")
    implementation("androidx.compose.ui:ui-tooling-preview:$compose")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.graphics:graphics-shapes:1.0.1")
    implementation("dev.chrisbanes.haze:haze:1.6.10")

    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    debugImplementation("androidx.compose.ui:ui-tooling:$compose")
    debugImplementation("androidx.compose.ui:ui-test-manifest:$compose")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:$compose")
}
