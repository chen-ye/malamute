import org.gradle.api.DefaultTask
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.CommandLineArgumentProvider
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

abstract class GenerateRobolectricDepsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val sdkFiles: ConfigurableFileCollection

    @get:Input
    abstract val sdkCoordinates: MapProperty<String, String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun writeProperties() {
        val out = outputFile.get().asFile
        out.parentFile.mkdirs()
        val props = Properties()
        sdkCoordinates.get().forEach { (coord, path) ->
            props.setProperty(coord, path)
        }
        out.outputStream().use { props.store(it, "Gradle-resolved Robolectric SDK jars") }
    }
}

class RobolectricDepsArgumentProvider(
    @get:Internal
    val depsFile: Provider<RegularFile>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> =
        listOf("-Drobolectric-deps.properties=${depsFile.get().asFile.absolutePath}")
}

val robolectricSdk = configurations.create("robolectricSdk") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

val prepareRobolectricDeps = tasks.register<GenerateRobolectricDepsTask>("prepareRobolectricDeps") {
    sdkFiles.from(robolectricSdk)
    sdkCoordinates.set(
        robolectricSdk.incoming.artifacts.resolvedArtifacts.map { artifacts ->
            artifacts.associate { artifact ->
                val id = artifact.id.componentIdentifier
                val coord = if (id is ModuleComponentIdentifier) {
                    "${id.group}:${id.module}:${id.version}"
                } else {
                    error("Unsupported Robolectric SDK artifact identifier: $id")
                }
                coord to artifact.file.absolutePath
            }
        }
    )
    outputFile.set(layout.buildDirectory.file("generated/robolectric/robolectric-deps.properties"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

android {
    namespace = "com.malamute.ski"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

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
        unitTests.all { test ->
            test.dependsOn(prepareRobolectricDeps)
            test.jvmArgumentProviders.add(
                RobolectricDepsArgumentProvider(prepareRobolectricDeps.flatMap { it.outputFile })
            )
            test.jvmArgs(
                "--enable-native-access=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
            )
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    sourceSets {
        getByName("androidTest") {
            assets.directories.add("../../compiler/build")
        }
    }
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
    robolectricSdk(libs.robolectric.android.all.sdk34)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
