plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":pb-session"))
    implementation("com.google.zxing:core:3.5.4")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.runtime:jbr-api:1.9.0")
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
}
tasks.processResources {
    from(rootProject.file("LICENSE"))
    from("packaging/atelier-icon.png")
    from(rootProject.layout.projectDirectory.dir("player-android/src/main/assets/skins/pb100")) {
        include("pb100-skin.png", "fx700p-skin.png", "fx700p-f-skin.png")
    }
}

val atelierVersion = "1.0.0"
tasks.jar { manifest.attributes("Implementation-Version" to atelierVersion) }

compose.desktop {
    application {
        mainClass = "org.digihori.pb.desktop.MainKt"
        if (System.getProperty("os.name").startsWith("Mac")) {
            jvmArgs += "-Xdock:name=Pokecom PB Atelier"
        }
        buildTypes.release.proguard {
            configurationFiles.from(project.file("compose-desktop.pro"))
        }
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            modules("jdk.charsets")
            packageName = "Pokecom PB Atelier"
            // Packaging metadata for an internal foundation build, not a public release.
            packageVersion = atelierVersion
            macOS {
                iconFile.set(project.file("packaging/atelier-icon.icns"))
                bundleID = "org.digihori.pb.atelier.foundation"
                minimumSystemVersion = "13.0"
            }
        }
    }
}
