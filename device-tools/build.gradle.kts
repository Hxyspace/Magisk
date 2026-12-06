import java.util.Properties

plugins {
    id("com.android.application") version "9.0.1"
}

val signing = providers.gradleProperty("configPath").orNull?.let { path ->
    Properties().apply { file(path).inputStream().use(::load) }
}

android {
    namespace = "io.github.hxyspace.zte.devicetools"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "io.github.hxyspace.zte.devicetools"
        minSdk = 33
        targetSdk = 34
        versionCode = 4
        versionName = "0.2.1"
        testInstrumentationRunner = "io.github.hxyspace.zte.devicetools.BackupInstrumentation"
    }

    if (signing != null) {
        val deviceManagerSigning = signingConfigs.create("distribution") {
            storeFile = rootProject.projectDir.parentFile.resolve(signing.getProperty("keyStore"))
            storePassword = signing.getProperty("keyStorePass")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPass")
        }
        buildTypes.getByName("release").signingConfig = deviceManagerSigning
    }

    buildFeatures {
        aidl = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

configurations.configureEach {
    // Device Manager has no bundled baseline profile or profile-install entry point.
    exclude(group = "androidx.profileinstaller", module = "profileinstaller")
}

dependencies {
    implementation("androidx.activity:activity:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.github.topjohnwu.libsu:core:6.0.0")
    implementation("com.github.topjohnwu.libsu:service:6.0.0")
}
