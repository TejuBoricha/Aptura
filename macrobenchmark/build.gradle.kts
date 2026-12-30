// Speed measurements and the generated baseline profile (launch audit IMP-08). Nothing of this module ships: it is a
// separate test APK that drives the app from outside. See docs/TESTING.md, "Speed".
plugins {
  alias(libs.plugins.android.test)
  alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "org.aptura.player.macrobenchmark"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        // The app runs from API 26. Seeding videos without a storage permission and a full profile need 29 and 33.
        minSdk = 33
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    targetProjectPath = ":app"
    sourceSets {
        // The same small clip the instrumented tests play.
        getByName("main").assets.directories.add("$rootDir/app/src/androidTest/assets")
    }
}

kotlin {
    jvmToolchain(17)
}

baselineProfile {
    // Whatever device or emulator is connected.
    useConnectedDevices = true
}

dependencies {
  implementation(libs.androidx.benchmark.macro.junit4)
  implementation(libs.androidx.test.ext.junit)
  implementation(libs.androidx.test.runner)
  implementation(libs.androidx.test.uiautomator)
}
