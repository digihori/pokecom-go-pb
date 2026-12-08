plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":pb-session"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.runtime:jbr-api:1.9.0")
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
}
tasks.processResources {
    from("packaging/atelier-icon.png")
    from(rootProject.layout.projectDirectory.dir("player-android/src/main/assets/skins/pb100")) {
        include("pb100-skin.png", "fx700p-skin.png", "fx700p-f-skin.png")
    }
}

compose.desktop {
    application {
        mainClass = "org.digihori.pb.desktop.MainKt"
        buildTypes.release.proguard {
            configurationFiles.from(project.file("compose-desktop.pro"))
        }
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            modules("jdk.charsets")
            packageName = "Pokecom PB Atelier"
            // Packaging metadata for an internal foundation build, not a public release.
            packageVersion = "1.0.0"
            macOS {
                iconFile.set(project.file("packaging/atelier-icon.icns"))
                bundleID = "org.digihori.pb.atelier.foundation"
                minimumSystemVersion = "13.0"
            }
        }
    }
}
