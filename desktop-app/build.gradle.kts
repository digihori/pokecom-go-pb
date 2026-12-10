import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask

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

val atelierVersion = "0.1.0"
val macBuildVersion = "1"
val atelierName = "Pokecom PB Atelier"
val isMac = System.getProperty("os.name").startsWith("Mac")
tasks.jar { manifest.attributes("Implementation-Version" to atelierVersion) }

compose.desktop {
    application {
        mainClass = "org.digihori.pb.desktop.MainKt"
        if (isMac) {
            jvmArgs += "-Xdock:name=Pokecom PB Atelier"
            javaHome = javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(21))
            }.get().metadata.installationPath.asFile.absolutePath
        }
        buildTypes.release.proguard {
            configurationFiles.from(project.file("compose-desktop.pro"))
        }
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            modules("jdk.charsets")
            packageName = atelierName
            packageVersion = atelierVersion
            macOS {
                // jpackage requires a positive major version on macOS.
                packageVersion = macBuildVersion
                packageBuildVersion = macBuildVersion
                dmgPackageVersion = macBuildVersion
                iconFile.set(project.file("packaging/atelier-icon.icns"))
                bundleID = "org.digihori.pb.atelier.foundation"
                minimumSystemVersion = "13.0"
            }
        }
    }
}

if (isMac) {
    val commands = providers
    tasks.withType<AbstractJPackageTask>().configureEach {
        val outputDirectory = destinationDir
        when (name) {
            "createDistributable", "createReleaseDistributable" -> {
                inputs.property("atelierPublicVersion", atelierVersion)
                doLast {
                    val app = outputDirectory.file("$atelierName.app").get().asFile
                    commands.exec {
                        commandLine("/usr/libexec/PlistBuddy",
                            "-c", "Set :CFBundleShortVersionString $atelierVersion",
                            app.resolve("Contents/Info.plist"))
                    }.result.get().assertNormalExitValue()
                    // Refresh the preview's ad-hoc signature after updating the plist.
                    commands.exec {
                        commandLine("/usr/bin/codesign", "--force", "--sign", "-",
                            "--preserve-metadata=entitlements,flags", app)
                    }.result.get().assertNormalExitValue()
                }
            }
            "packageDmg", "packageReleaseDmg" -> {
                inputs.property("atelierPublicVersion", atelierVersion)
                doLast {
                    val dmg = outputDirectory.file("$atelierName-$macBuildVersion.dmg").get().asFile
                    Files.move(
                        dmg.toPath(),
                        dmg.resolveSibling("$atelierName-$atelierVersion.dmg").toPath(),
                        REPLACE_EXISTING,
                    )
                }
            }
        }
    }
}
