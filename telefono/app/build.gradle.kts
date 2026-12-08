plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.eelnicoo.telefono"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.eelnicoo.telefono"
        minSdk = 34
        targetSdk = 36
        versionCode = 33
        versionName = "1.11.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // Clave propia de la app (en el repo) para que cada compilación se pueda
        // instalar encima de la anterior sin desinstalar.
        create("telefono") {
            storeFile = file("telefono.keystore")
            storePassword = "telefono"
            keyAlias = "telefono"
            keyPassword = "telefono"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("telefono")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("telefono")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        aidl = true
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "THIRD_PARTY_NOTICE.txt") }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-process:2.10.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.0")
    // Shizuku: grabar el audio de la llamada (las dos voces) con permisos de ADB
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
