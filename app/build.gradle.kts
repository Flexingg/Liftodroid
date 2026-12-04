plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.liftodroid"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.liftodroid"
        minSdk = 28
        targetSdk = 35
        // CI passes these from the release tag (v1.2.3 -> 1.2.3) and the run number.
        versionCode = providers.gradleProperty("versionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("versionName").getOrElse("1.0.0")
        buildConfigField("String", "API_BASE_URL", "\"https://www.liftosaur.com/api/v1/\"")
    }

    signingConfigs {
        // One fixed key for every build, local or CI. Android only installs an update over an existing app when
        // both are signed with the same key; the default debug key is generated per machine, so each CI release
        // used to carry a different signature and could only be installed after uninstalling. This key is for
        // sideloading from a private repo. For anything public, replace it with a secret keystore (see README).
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
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            val localTrustStore = file("/home/antigravity/truststore.jks")
            if (localTrustStore.exists()) {
                it.jvmArgs(
                    "-Djavax.net.ssl.trustStore=${localTrustStore.absolutePath}",
                    "-Djavax.net.ssl.trustStorePassword=changeit",
                    "-Dhttp.proxyHost=127.0.0.1",
                    "-Dhttp.proxyPort=44449",
                    "-Dhttps.proxyHost=127.0.0.1",
                    "-Dhttps.proxyPort=44449"
                )
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // Material 3 Expressive (MaterialExpressiveTheme, MotionScheme.expressive, button groups, LoadingIndicator).
        freeCompilerArgs.add("-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
    }
}


dependencies {
    implementation(project(":core"))
    implementation(libs.play.services.wearable)
    // play-services pulls in Fragment 1.0; the Activity Result API needs 1.3+.
    implementation(libs.androidx.fragment)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.health.connect)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.zxing.core)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coil.compose)


    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.health.connect.testing)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
