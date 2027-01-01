plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.kerneldroid.karchiver.text"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
    }
}

// Use the module location in standalone builds and when included by KArchiver.
abstract class PackageToolsLicense : DefaultTask() {
    @get:InputFile abstract val licenseFile: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun packageLicense() {
        licenseFile.get().asFile.copyTo(
            outputDir.file("licenses/karchiver-tools-GPL-3.0-only.txt").get().asFile,
            overwrite = true
        )
    }
}

androidComponents.onVariants { variant ->
    val license = tasks.register<PackageToolsLicense>("packageToolsLicense${variant.name.replaceFirstChar { it.uppercaseChar() }}") {
        licenseFile.set(layout.projectDirectory.file("../LICENSE"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(license, PackageToolsLicense::outputDir)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.material.kolor)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
}
