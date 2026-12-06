plugins { alias(libs.plugins.kotlin.multiplatform) }
kotlin {
    jvm()
    if (providers.gradleProperty("checkPlayerIos").orNull == "true") {
        iosSimulatorArm64()
    }
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            api(project(":pb-core"))
            api(libs.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
