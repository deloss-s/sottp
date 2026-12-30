plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "net.delosss.home.iptv.player"
    compileSdk { version = release(37) }
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.coroutines.android)
    api(libs.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.rtsp)
    implementation(libs.media3.rtmp)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.libvlc)
}
