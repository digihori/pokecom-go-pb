plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("com.android.kotlin.multiplatform.library") version "9.3.1"
}
kotlin {
    android {
        namespace = "org.digihori.pb.foundationprobe"
        compileSdk = 36
        minSdk = 24
        withHostTestBuilder {}.configure {}
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }
    jvm()
    iosSimulatorArm64 {
        binaries.framework { baseName = "FoundationProbe" }
        // Compare numerical performance with optimization; default tests remain Debug.
        binaries.test(listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE))
        testRuns.create("release") {
            setExecutionSourceFrom(binaries.getTest(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE))
        }
    }
    iosArm64 { binaries.framework { baseName = "FoundationProbe" } }
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            implementation("com.ionspin.kotlin:bignum:0.3.10")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
        }
        getByName("androidDeviceTest").dependencies {
            implementation("androidx.test:runner:1.7.0")
            implementation(kotlin("test-junit"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
        }
    }
}


tasks.register<JavaExec>("sessionBench") {
    dependsOn("jvmMainClasses")
    mainClass.set("pb.evaluation.SessionBenchKt")
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
}
