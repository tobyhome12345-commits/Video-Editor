plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val media3 = "1.10.1"

android {
    namespace = "com.skygrade.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.skygrade.app"
        minSdk = 31
        targetSdk = 36
        // CI passes its run number, so every build installs as an update over the last one.
        versionCode = (findProperty("buildNumber") as String?)?.toInt() ?: 1
        versionName = "0.1.$versionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Tests run against the release build. CI then re-signs that same tested APK with the real key.
    testBuildType = "release"

    buildTypes {
        release {
            // Leaves out the parts of libraries the app never uses, which is most of them.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro", "keep-tests.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // The LUTs that come with the app. Not in the normal assets folder, because the Windows app copies that one.
    sourceSets["main"].assets.srcDir("src/main/looks")

    // The device tests import the starter LUT that people download.
    sourceSets["androidTest"].assets.srcDir("../luts")

    // The stabiliser, built from native/ by tools/build_native.sh. Phones use arm64, the test emulator x86_64.
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Media3's effect, scrubbing and transformer APIs are all marked unstable.
    lint { disable += "UnsafeOptInUsageError" }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-transformer:$media3")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
