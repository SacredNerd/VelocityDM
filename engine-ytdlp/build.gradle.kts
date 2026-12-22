plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.velocitydm.engine.ytdlp"
    compileSdk = 34

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core-storage"))
    implementation(project(":engine-aria2"))
    implementation(project(":engine-netmerge"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    api(libs.youtubedl.library)
    api(libs.youtubedl.ffmpeg)
    api(libs.youtubedl.aria2c)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
