plugins {
    id("com.android.application")
}

android {
    namespace = "com.touchguard.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.touchguard.app"
        // 26 起可用自适应图标，且覆盖 2017 年之后全部机型（本工具只服务现代手机）。
        minSdk = 26
        targetSdk = 36
        versionCode = 9
        versionName = "1.4.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // 说明：个人自用，release 也不混淆（minify 默认 false），故不配置 buildTypes/proguard。
}
