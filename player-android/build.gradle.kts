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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

abstract class CopyPlayerSample : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sample: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun copySample() {
        val source = sample.get().asFile
        source.copyTo(assets.file(source.name).get().asFile, overwrite = true)
    }
}

val preparePlayerSample by tasks.registering(CopyPlayerSample::class) {
    sample.set(rootProject.layout.projectDirectory.file("examples/first-edition.bas"))
    assets.set(layout.buildDirectory.dir("generated/player-sample"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(preparePlayerSample, CopyPlayerSample::assets)
}

dependencies {
    implementation(project(":pb-session"))
}
