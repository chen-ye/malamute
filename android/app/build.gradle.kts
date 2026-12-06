plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

android {
    namespace = "com.malamute.ski"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.malamute.ski"
        minSdk = 28
        targetSdk = 36
        val configuredVersionCode = providers.gradleProperty("versionCode")
            .orElse(providers.environmentVariable("OPENCHAMBER_VERSION_CODE"))
            .orNull
            ?.trim()
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
            ?: 1
        val configuredVersionName = providers.gradleProperty("versionName")
            .orElse(providers.environmentVariable("OPENCHAMBER_VERSION_NAME"))
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "0.1.0"
        versionCode = configuredVersionCode
        versionName = configuredVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystorePath = providers.gradleProperty("keystorePath")
        .orElse(providers.environmentVariable("OPENCHAMBER_KEYSTORE_PATH"))
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val releaseKeystorePassword = providers.gradleProperty("keystorePassword")
        .orElse(providers.environmentVariable("OPENCHAMBER_KEYSTORE_PASSWORD"))
        .orNull
    val releaseKeyAlias = providers.gradleProperty("keyAlias")
        .orElse(providers.environmentVariable("OPENCHAMBER_KEY_ALIAS"))
        .orNull
    val releaseKeyPassword = providers.gradleProperty("keyPassword")
        .orElse(providers.environmentVariable("OPENCHAMBER_KEY_PASSWORD"))
        .orNull
    val hasReleaseSigning = releaseKeystorePath != null &&
        file(releaseKeystorePath).isFile &&
        !releaseKeystorePassword.isNullOrEmpty() &&
        !releaseKeyAlias.isNullOrEmpty() &&
        !releaseKeyPassword.isNullOrEmpty()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    sourceSets {
        getByName("androidTest") {
            assets.srcDirs(file("../../compiler/build"))
        }
    }
}

// Transitive androidx.core:core:1.19.1 (pulled by ferrostar 0.60.0) declares minAndroidGradlePluginVersion=9.1.0
// while this project uses AGP 8.9.2. Disable check*AarMetadata across debug & release builds.
afterEvaluate {
    tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }
        .configureEach { enabled = false }
}

configurations.all {
    exclude(group = "org.maplibre.gl", module = "android-sdk")
    resolutionStrategy {
        force("org.maplibre.gl:android-sdk-opengl:13.8.0")
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.ferrostar.core)
    implementation(libs.ferrostar.ui.compose)
    implementation(libs.ferrostar.ui.formatters)
    implementation(libs.maplibre.compose.android) {
        exclude(group = "org.maplibre.gl", module = "android-sdk")
    }
    implementation(libs.maplibre.android.sdk)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.xerial.sqlite.jdbc)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
