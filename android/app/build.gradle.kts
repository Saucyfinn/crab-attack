import java.util.Properties

plugins {
    id("com.android.application")
    // Crash reports from players' phones go to the Crab Attack Firebase project (google-services.json).
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
}

android {
    namespace = "com.saucyfinn.crabattack"
    // Google Play only takes new apps that target a recent Android version.
    compileSdk = 36

    defaultConfig {
        applicationId = "com.saucyfinn.crabattack"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0"
    }

    // Upload key for Google Play, as in Spitball AR. keystore.properties (never committed) holds:
    // storeFile, storePassword, keyAlias, keyPassword. Without it, release builds are unsigned.
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (!keystoreProps.getProperty("storePassword").isNullOrBlank()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.1.0"))
    implementation("com.google.firebase:firebase-crashlytics")
    // Crab Attack AR (ar/): the camera, motion tracking, surfaces and depth. Optional, so phones without AR still get the beach game.
    implementation("com.google.ar:core:1.57.0")
    testImplementation("junit:junit:4.13.2")
}

// Bundle the web game straight from the repo root so the app never runs a stale copy.
abstract class CopyWebGame : DefaultTask() {
    @get:InputFile
    abstract val page: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        page.get().asFile.copyTo(outputDir.get().file("index.html").asFile, overwrite = true)
    }
}

val copyWebGame = tasks.register<CopyWebGame>("copyWebGame") {
    page.set(rootProject.layout.projectDirectory.file("../index.html"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyWebGame, CopyWebGame::outputDir)
    }
}
