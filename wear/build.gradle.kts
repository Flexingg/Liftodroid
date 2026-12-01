plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * LiftoDroid for Wear OS: run a Liftosaur workout from the watch alone (LTE or Wi-Fi), with heart rate and
 * calories from Health Services saved to Health Connect.
 *
 * Same applicationId and signing key as the phone app: that's what lets the two talk over the Wearable Data Layer
 * (the phone hands over the API key; the watch hands back workouts for Health Connect) and lets Play pair them.
 */
android {
    namespace = "app.liftodroid.wear"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.liftodroid"
        // Wear OS 4+. The double-pinch gesture lights up on Wear OS 7 (Pixel Watch 3 and newer); older watches use touch.
        minSdk = 33
        targetSdk = 36
        // Wear builds use their own version-code range so Play can hold both APKs under one listing.
        versionCode = 100_000 + providers.gradleProperty("versionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("versionName").getOrElse("1.0.0")
        buildConfigField("String", "API_BASE_URL", "\"https://www.liftosaur.com/api/v1/\"")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/liftodroid.jks")
            storePassword = "liftodroid"
            keyAlias = "liftodroid"
            keyPassword = "liftodroid"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            // ./gradlew :wear:testDebugUnitTest -Pwear.screenshots=/abs/dir saves round-watch renders as PNGs.
            project.findProperty("wear.screenshots")?.let { test.systemProperty("wear.screenshots", it) }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.wear.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.activity.compose)
    implementation(libs.wear.lifecycle.viewmodel.compose)
    implementation(libs.wear.lifecycle.runtime.compose)
    implementation(libs.wear.lifecycle.service)

    implementation(libs.wear.core)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material3)
    implementation(libs.wear.protolayout.expression)
    implementation(libs.wear.complications.data.source.ktx)
    implementation(libs.wear.ongoing)
    implementation(libs.wear.input)
    implementation(libs.health.services)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.wear.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
