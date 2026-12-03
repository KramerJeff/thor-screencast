plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.thorcast.sender"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.thorcast.sender"
        minSdk = 33
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.androidx.appcompat)
}
