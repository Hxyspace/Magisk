plugins {
    id("com.android.application")
}

android {
    namespace = "com.topjohnwu.magisk.bootstub"
    enableKotlin = false

    defaultConfig {
        applicationId = "com.topjohnwu.magisk"
        versionCode = 1
        versionName = "1.0"
        val upgradeUrl = Config["stubApkUrl"]
            ?: "https://github.com/Hxyspace/Magisk/releases/download/v30.7-pinned/Magisk-v30.7.apk"
        require(upgradeUrl.startsWith("https://"))
        buildConfigField("String", "MANAGER_APK_URL", "\"$upgradeUrl\"")
        buildConfigField("int", "MANAGER_VERSION_CODE", "${Config.versionCode}")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
        }
    }
}

setupAppCommon(extraApkComment = "autoSuStub=1\n")

dependencies {
    implementation(project(":shared"))
}
