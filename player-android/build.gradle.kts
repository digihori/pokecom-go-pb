plugins {
    id("com.android.application")
}

android {
    namespace = "org.digihori.pb.player"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "org.digihori.pb.player"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1"
    }
    sourceSets["main"].assets.srcDir(rootProject.file("docs/player-content"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

abstract class PackagePlayerLicense : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val license: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun packageLicense() {
        license.get().asFile.copyTo(assets.file("LICENSE").get().asFile, overwrite = true)
    }
}

val packagePlayerLicense by tasks.registering(PackagePlayerLicense::class) {
    license.set(rootProject.layout.projectDirectory.file("LICENSE"))
    assets.set(layout.buildDirectory.dir("generated/player-license"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(packagePlayerLicense, PackagePlayerLicense::assets)
}

dependencies {
    implementation(project(":pb-session"))
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.core:core:1.13.1")
}
