plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "com.gameocr.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.gameocr.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "1.0.0-reader"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets {
        getByName("main") {
            manifest.srcFile("src/reader/AndroidManifest.xml")
            java.setSrcDirs(listOf("src/reader/java"))
            res.setSrcDirs(listOf("src/reader/res"))
        }
    }
    packaging {
        resources { excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1") }
    }
}
dependencies {
    implementation(libs.mlkit.text.recognition)
}
