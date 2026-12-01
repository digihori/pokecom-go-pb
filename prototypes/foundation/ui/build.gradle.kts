plugins {
    kotlin("multiplatform")
    id("org.jetbrains.compose") version "1.12.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}
kotlin {
    jvm()
    iosSimulatorArm64 { binaries.framework { baseName = "SessionUIProbe"; isStatic = true } }
    iosArm64 { binaries.framework { baseName = "SessionUIProbe"; isStatic = true } }
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            implementation(project(":"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation("org.jetbrains.runtime:jbr-api:1.9.0")
        }
        commonTest.dependencies {implementation(kotlin("test"))}
    }
}
compose.desktop {
    application {
        mainClass = "pb.evaluation.ui.DesktopKt"
        buildTypes.release.proguard {
            configurationFiles.from(project.file("compose-desktop.pro"))
        }
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            packageName = "PBSessionProbe"
            // jpackage on macOS requires a positive major version. This is a probe package only.
            packageVersion = "1.0.0"
            macOS {
                bundleID = "org.digihori.pb.sessionprobe.desktop"
                minimumSystemVersion = "13.0"
            }
        }
    }
}
