plugins {
    id("com.android.application") version "8.8.2"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

val keystore = providers.environmentVariable("SKY_KEYSTORE")
val password = providers.environmentVariable("SKY_KEY_PASSWORD")
val yandexClientId = providers.gradleProperty("skyYandexClientId")
    .orElse(providers.environmentVariable("SKY_YANDEX_CLIENT_ID"))
    .map(String::trim)
val yandexId = yandexClientId.orNull.orEmpty().ifEmpty { "sky-unconfigured" }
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
        versionCode = 7
        versionName = "0.4.2"
        manifestPlaceholders["YANDEX_CLIENT_ID"] = yandexId
        manifestPlaceholders["YANDEX_LOGIN_ENABLED"] = (yandexId != "sky-unconfigured").toString()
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures { compose = true }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("com.yandex.android:authsdk:3.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
    constraints {
        implementation("org.bouncycastle:bcprov-jdk15to18:1.83")
        implementation("org.bouncycastle:bcpkix-jdk15to18:1.83")
        implementation("org.bouncycastle:bcutil-jdk15to18:1.83")
    }
}
