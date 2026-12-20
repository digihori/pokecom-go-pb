plugins { alias(libs.plugins.kotlin.multiplatform) }
kotlin {
    jvm()
    if (providers.gradleProperty("includeWeb").orNull == "true") js { browser() }
    if (providers.gradleProperty("checkPlayerIos").orNull == "true" &&
        providers.gradleProperty("includePlayerIos").orNull != "true") {
        iosSimulatorArm64()
    }
    if (providers.gradleProperty("includePlayerIos").orNull == "true") {
        iosArm64()
        iosSimulatorArm64()
    }
    jvmToolchain(21)
    sourceSets.commonMain.dependencies { implementation(libs.bignum) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
