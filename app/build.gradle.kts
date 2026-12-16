plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "de.pierelucas.openjobnet"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.pierelucas.openjobnet"
        minSdk = 29
        targetSdk = 36
        versionCode = 5
        versionName = "0.5.0"
    }

    // Release-Signatur: Werte kommen aus ~/.gradle/gradle.properties (nie aus dem Repo).
    // Fehlen sie, wird die Release-APK unsigniert gebaut.
    val releaseStore = providers.gradleProperty("OPENJOBNET_KEYSTORE").orNull
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = providers.gradleProperty("OPENJOBNET_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("OPENJOBNET_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("OPENJOBNET_KEY_PASSWORD").get()
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        if (providers.gradleProperty("openjobnet.isolatedDebug").orNull == "true") {
            debug {
                applicationIdSuffix = ".debug"
                versionNameSuffix = "-debug"
            }
        }

        release {
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Temporary smoke-test variant: same R8 as release, own applicationId, debug-signed.
        // Enabled only with -Popenjobnet.releaseTest=true so a normal assembleRelease is unchanged.
        if (providers.gradleProperty("openjobnet.releaseTest").orNull == "true") {
            create("releaseTest") {
                initWith(getByName("release"))
                applicationIdSuffix = ".releasetest"
                versionNameSuffix = "-releasetest"
                signingConfig = signingConfigs.getByName("debug")
                isDebuggable = true // so files/demo.flag is honored (BuildConfig.DEBUG)
                isMinifyEnabled = true
                isShrinkResources = true
                matchingFallbacks += "release"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "/META-INF/LICENSE*"
        resources.excludes += "/META-INF/NOTICE*"
    }
}

dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("cz.msebera.android:httpclient:4.5.8")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.security.crypto)
    implementation(libs.android.mail)
    implementation(libs.android.activation)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
