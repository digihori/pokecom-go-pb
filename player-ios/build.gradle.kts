plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "PBPlayerCore"
            isStatic = true
        }
    }
    sourceSets.iosMain.dependencies { implementation(project(":pb-session")) }
}
