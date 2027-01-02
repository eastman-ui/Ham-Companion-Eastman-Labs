import java.util.Properties

// Release signing reads keystore.properties (gitignored, never committed).
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.eastmanlabs.hamcompanion"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.eastmanlabs.hamcompanion"
        minSdk = 33
        targetSdk = 37
        versionCode = 92
        versionName = "0.9.82"
        // Galaxy S23 FE is arm64; dropping other ABIs cuts MapLibre's native libraries from the APK.
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        if (keystoreProps.isNotEmpty()) create("release") {
            storeFile = file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(project(":brouter")) // finds hiking routes on the phone
    implementation(libs.maplibre)
    implementation(libs.okhttp) // SondeHub's live feed. Already in the app: MapLibre uses it
    implementation(libs.mlkit.text) // reads repeater details from a photo, on the phone
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.androidx.test.core)
}

// Ship the FCC callsign database (built on the Mac by tools/callsign-db into data/, gitignored) inside the APK.
// Without data/callsigns.sqlite the build still works; the app then falls back to More → Callsigns.
abstract class BundleCallsignDb : DefaultTask() {
    @get:InputFile @get:Optional abstract val db: RegularFileProperty
    @get:Input @get:Optional abstract val asOf: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @TaskAction fun run() {
        val out = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val src = db.orNull?.asFile ?: return
        File(out, "callsigns").mkdirs()
        src.copyTo(File(out, "callsigns/callsigns.sqlite"))
        File(out, "callsigns/callsigns.properties").writeText("as_of=${asOf.get()}\n")
    }
}
val callsignDb = rootProject.layout.projectDirectory.file("data/callsigns.sqlite")
val bundleCallsignDb = tasks.register<BundleCallsignDb>("bundleCallsignDb") {
    if (callsignDb.asFile.exists()) {
        db.set(callsignDb)
        asOf.set(providers.exec { commandLine("sqlite3", callsignDb.asFile.path, "SELECT value FROM meta WHERE key='as_of'") }
            .standardOutput.asText.map { it.trim() })
    }
    outputDir.set(layout.buildDirectory.dir("generated/callsign-assets"))
}
androidComponents {
    onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(bundleCallsignDb, BundleCallsignDb::outputDir) }
}
