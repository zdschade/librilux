plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.librilux.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.librilux.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-stage1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val keystoreFilePath = System.getenv("KEYSTORE_FILE")
        ?: project.rootProject.file("local.properties").takeIf { it.exists() }?.let { propFile ->
            java.util.Properties().apply { propFile.inputStream().use { load(it) } }
                .getProperty("RELEASE_KEYSTORE_PATH")
        }
    val keystoreFile = keystoreFilePath?.let { file(it) }

    signingConfigs {
        create("release") {
            if (keystoreFile != null && keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                    ?: project.rootProject.file("local.properties").takeIf { it.exists() }?.let { propFile ->
                        java.util.Properties().apply { propFile.inputStream().use { load(it) } }
                            .getProperty("RELEASE_KEYSTORE_PASSWORD")
                    }
                keyAlias = System.getenv("KEY_ALIAS")
                    ?: project.rootProject.file("local.properties").takeIf { it.exists() }?.let { propFile ->
                        java.util.Properties().apply { propFile.inputStream().use { load(it) } }
                            .getProperty("RELEASE_KEY_ALIAS")
                    }
                keyPassword = System.getenv("KEY_PASSWORD")
                    ?: project.rootProject.file("local.properties").takeIf { it.exists() }?.let { propFile ->
                        java.util.Properties().apply { propFile.inputStream().use { load(it) } }
                            .getProperty("RELEASE_KEY_PASSWORD")
                    }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (keystoreFile?.exists() == true) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.documentfile)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Coroutines & JSON Serialization (for backups & external IDs)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Unit testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.ui.tooling)
}

