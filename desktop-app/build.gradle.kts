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
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
}
compose.desktop {
    application {
        mainClass = "org.digihori.pb.desktop.MainKt"
        nativeDistributions {
            packageName = "Pokecom PB Atelier"
            // Packaging metadata for an internal foundation build, not a public release.
            packageVersion = "1.0.0"
            macOS {
                bundleID = "org.digihori.pb.atelier.foundation"
                minimumSystemVersion = "13.0"
            }
        }
    }
}
