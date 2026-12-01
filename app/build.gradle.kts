plugins {
    id("com.android.application")
}

android {
    namespace = "pl.bartek.stm8flash"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "pl.bartek.stm8flash"
        minSdk = 28
        targetSdk = 31
        versionCode = 3
        versionName = "0.3"
    }

    // poza Google Play — targetSdk 31 jak w tof-scanner (bez wymogów API 33+)
    lint { disable += "ExpiredTargetSdkVersion" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// test IntelHex czyta prawdziwy obraz FW z ../../build (jeśli zbudowany)
tasks.withType<Test>().configureEach {
    systemProperty("fw.ihx", rootProject.file("../build/trvfw.ihx").absolutePath)
}
