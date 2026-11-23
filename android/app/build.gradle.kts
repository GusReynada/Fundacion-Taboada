plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.fundaciontaboada.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.fundaciontaboada.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // URLs del sitio desplegado en Hostinger.
        // Si algún día cambias de dominio, solo edita estas dos líneas y genera el APK.
        buildConfigField(
            "String",
            "APP_BASE_URL",
            "\"https://lavender-whale-652402.hostingersite.com\""
        )
        buildConfigField(
            "String",
            "APP_START_URL",
            "\"https://lavender-whale-652402.hostingersite.com/alumnos\""
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.swiperefreshlayout)
}
