plugins {
    id("com.android.application")
}

android {
    namespace = "pl.bartek.stm8flash"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "pl.bartek.stm8flash"
        minSdk = 31
        targetSdk = 31
        versionCode = 1
        versionName = "0.1"
    }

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
