plugins { alias(libs.plugins.kotlin.multiplatform) }
kotlin {
    jvm()
    if (providers.gradleProperty("checkPlayerIos").orNull == "true") {
        iosSimulatorArm64()
    }
    jvmToolchain(21)
    sourceSets.commonMain.dependencies { implementation(libs.bignum) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
