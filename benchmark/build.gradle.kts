plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
}

// Macrobenchmarks for the chat-open path: `./gradlew :benchmark:connectedBenchmarkAndroidTest` on a phone (or an
// emulator, for relative numbers) with the benchmark build paired to a workspace once. See docs/native-android/PERF.md.
android {
    namespace = "bot.openbot.nativeapp.benchmark"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        for (variant in listOf("benchmark", "profile")) {
            create(variant) {
                isDebuggable = true
                signingConfig = getByName("debug").signingConfig
                matchingFallbacks += listOf("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType in listOf("benchmark", "profile") }
}

dependencies {
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
