fun git(vararg args: String): String = ProcessBuilder("git", *args)
    .directory(rootDir).redirectErrorStream(true).start()
    .let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }

// Version automatique : MAJEUR.MINEUR fixe + nombre de commits ; code = minutes depuis 2026-01-01 UTC
val versionMajeurMineur = "1.0"
// Décalage : commits regroupés avant le push du 2026-12-30 (jamais de version en arrière).
val versionAuto = "$versionMajeurMineur.${git("rev-list", "--count", "HEAD").toIntOrNull()?.plus(36) ?: 0}"
val codeAuto = ((System.currentTimeMillis() / 1000 - 1767225600) / 60).toInt()

// The animated review is one file, shared with the PC tool: copied into the assets at build time, no versioned copy
abstract class CopierGabarit : DefaultTask() {
    @get:InputFile
    abstract val gabarit: RegularFileProperty

    @get:OutputDirectory
    abstract val sortie: DirectoryProperty

    @TaskAction
    fun copier() {
        gabarit.get().asFile.copyTo(sortie.get().asFile.resolve("gabarit.html"), overwrite = true)
    }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jlleitschuh.gradle.ktlint")
}

android {
    namespace = "fr.foulee.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.eloi.foulee"
        minSdk = 26
        targetSdk = 35
        versionCode = codeAuto
        versionName = versionAuto
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Same key as the debug build: the release APK installs over it and keeps the data
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // Tests locaux (Robolectric) : ressources Android et fuseau fixe pour des dates reproductibles
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("user.timezone", "Europe/Paris")
            // Le TLS de la JVM, pas Conscrypt : installé par Robolectric dans la même JVM, il casse les vrais serveurs TLS des tests
            it.systemProperty("robolectric.conscryptMode", "OFF")
        }
    }
}

val copierGabarit = tasks.register<CopierGabarit>("copierGabarit") {
    gabarit.set(rootDir.resolve("../outils/rewind/gabarit.html"))
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(copierGabarit, CopierGabarit::sortie) }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
