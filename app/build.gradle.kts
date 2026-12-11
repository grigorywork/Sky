plugins {
    id("com.android.application") version "8.8.2"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

val keystore = providers.environmentVariable("SKY_KEYSTORE")
val password = providers.environmentVariable("SKY_KEY_PASSWORD")
providers.gradleProperty("skyBuildDirectory").orNull?.let {
    layout.buildDirectory.set(file(it))
}

android {
    namespace = "com.mss9ln.sky"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mss9ln.sky"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
    }

    signingConfigs {
        create("sky") {
            keystore.orNull?.let { storeFile = file(it) }
            storePassword = password.orNull
            keyPassword = password.orNull
            keyAlias = "sky"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("sky")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
}
