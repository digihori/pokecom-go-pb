plugins { alias(libs.plugins.kotlin.multiplatform) }
kotlin {
    jvm()
    jvmToolchain(21)
    sourceSets.commonMain.dependencies { implementation(libs.bignum) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
