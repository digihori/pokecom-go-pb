import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask

val isMac = System.getProperty("os.name").startsWith("Mac")
val isWindows = System.getProperty("os.name").startsWith("Windows")

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":pb-session"))
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.fazecast:jSerialComm:2.11.4")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.runtime:jbr-api:1.9.0")
    implementation("net.java.dev.jna:jna:5.18.1")
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
}
tasks.processResources {
    from(rootProject.file("LICENSE"))
    from(if (isMac) "packaging/atelier-icon.png" else "packaging/atelier-icon-native.png") {
        rename { "atelier-icon.png" }
    }
    from(rootProject.layout.projectDirectory.dir("player-android/src/main/assets/skins/pb100")) {
        include("pb100-skin.png", "fx700p-skin.png", "fx700p-f-skin.png")
    }
}

val atelierVersion = "1.1.0"
val macBuildVersion = "11"
val atelierName = "PokecomPBAtelier"
tasks.jar { manifest.attributes("Implementation-Version" to atelierVersion) }

compose.desktop {
    application {
        mainClass = "org.digihori.pb.desktop.MainKt"
        javaHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }.get().metadata.installationPath.asFile.absolutePath
        if (isMac) {
            jvmArgs += "-Xdock:name=$atelierName"
        }
        buildTypes.release.proguard {
            configurationFiles.from(project.file("compose-desktop.pro"))
        }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            modules("jdk.charsets")
            packageName = atelierName
            packageVersion = atelierVersion
            vendor = "Y Horiuchi"
            description = "A desktop environment for CASIO PB-100 series BASIC"
            windows {
                iconFile.set(project.file("packaging/atelier-icon.ico"))
                upgradeUuid = "225C9A03-A044-441A-A675-40F323CCFDC0"
                menu = true
                shortcut = true
            }
            linux {
                iconFile.set(project.file("packaging/atelier-icon-native.png"))
                packageName = "pokecom-pb-atelier"
                debMaintainer = "digihori@users.noreply.github.com"
                menuGroup = "Development"
                shortcut = true
            }
            macOS {
                // jpackage requires a positive major version on macOS.
                packageVersion = macBuildVersion
                packageBuildVersion = macBuildVersion
                dmgPackageVersion = macBuildVersion
                dockName = atelierName
                iconFile.set(project.file("packaging/atelier-icon.icns"))
                bundleID = "org.digihori.pb.atelier.foundation"
                minimumSystemVersion = "13.0"
                entitlementsFile.set(project.file("packaging/atelier-macos-entitlements.plist"))
                infoPlist {
                    extraKeysRawXml = """<key>CFBundleDisplayName</key><string>$atelierName</string>
                        <key>NSMicrophoneUsageDescription</key><string>Record cassette audio from a connected pocket computer.</string>"""
                }
                signing {
                    providers.environmentVariable("PB_MAC_SIGNING_IDENTITY").orNull?.let {
                        sign.set(true)
                        identity.set(it)
                    }
                    providers.environmentVariable("PB_MAC_SIGNING_KEYCHAIN").orNull?.let {
                        keychain.set(it)
                    }
                }
            }
        }
    }
}

if (isWindows) {
    val localizeMsi = layout.projectDirectory.file("packaging/localize-msi.ps1")
    tasks.withType<AbstractJPackageTask>().configureEach {
        if (targetFormat == TargetFormat.Msi) {
            val imageTask = if (name == "packageReleaseMsi") "createReleaseDistributable" else "createDistributable"
            val image = tasks.named<AbstractJPackageTask>(imageTask)
            dependsOn(image)
            // Keep the input available when jpackage runs again for the second language.
            appImage.set(image.flatMap { it.destinationDir }.map { it.dir(atelierName) })
            val argumentsFile = layout.buildDirectory.file("compose/tmp/$name.args.txt")
            val outputDirectory = destinationDir
            val jdk = javaHome
            val wix = wixToolsetDir
            val commands = providers
            val shell = providers.environmentVariable("PB_MSI_POWERSHELL").orElse("powershell.exe")
            inputs.files(localizeMsi, layout.projectDirectory.file("packaging/AtelierMsiStorage.cs"))
            doLast {
                val localization = commands.exec {
                    isIgnoreExitValue = true
                    commandLine(
                        shell.get(), "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                        "-File", localizeMsi.asFile, "-ArgumentsFile", argumentsFile.get().asFile,
                        "-OutputDirectory", outputDirectory.get().asFile, "-JavaHome", jdk.get(),
                        "-WixDirectory", wix.get().asFile,
                    )
                }
                val output = localization.standardOutput.asText.get().trim()
                if (output.isNotEmpty()) logger.lifecycle(output)
                val errors = localization.standardError.asText.get().trim()
                if (errors.isNotEmpty()) logger.warn(errors)
                localization.result.get().assertNormalExitValue()
            }
        }
    }
}

if (isMac) {
    val commands = providers
    val signing = compose.desktop.application.nativeDistributions.macOS.signing
    val signMac = signing.sign.get()
    val signArgs = if (signMac) {
        val identity = signing.identity.get()
        val certificate = if (identity.startsWith("Developer ID Application: ")) {
            identity
        } else {
            "Developer ID Application: $identity"
        }
        listOf("--sign", certificate, "--timestamp") +
            signing.keychain.orNull?.let { listOf("--keychain", it) }.orEmpty()
    } else {
        listOf("--sign", "-")
    }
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
                    // Updating Info.plist invalidates the outer signature.
                    commands.exec {
                        commandLine(
                            listOf("/usr/bin/codesign", "--force", "--preserve-metadata=entitlements,flags") +
                                signArgs + app.absolutePath,
                        )
                    }.result.get().assertNormalExitValue()
                }
            }
            "packageDmg", "packageReleaseDmg" -> {
                val volumeIcon = layout.projectDirectory.file("packaging/atelier-dmg-volume.icns")
                val volumeIconScript = rootProject.layout.projectDirectory.file("tools/set-dmg-volume-icon.sh")
                inputs.files(volumeIcon, volumeIconScript)
                inputs.property("atelierPublicVersion", atelierVersion)
                doLast {
                    val dmg = outputDirectory.file("$atelierName-$macBuildVersion.dmg").get().asFile
                    commands.exec {
                        commandLine("/bin/sh", volumeIconScript.asFile, dmg, volumeIcon.asFile)
                    }.result.get().assertNormalExitValue()
                    val releaseDmg = dmg.resolveSibling("Pokecom-PB-Atelier-$atelierVersion.dmg")
                    Files.move(
                        dmg.toPath(),
                        releaseDmg.toPath(),
                        REPLACE_EXISTING,
                    )
                    if (signMac) {
                        commands.exec {
                            commandLine(listOf("/usr/bin/codesign", "--force") + signArgs + releaseDmg.absolutePath)
                        }.result.get().assertNormalExitValue()
                        commands.exec {
                            commandLine("/usr/bin/codesign", "--verify", "--strict", releaseDmg)
                        }.result.get().assertNormalExitValue()
                    }
                }
            }
        }
    }
}
