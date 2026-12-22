import java.security.MessageDigest

plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    js {
        browser()
        binaries.executable()
    }
    sourceSets.jsMain.dependencies { implementation(project(":pb-session")) }
}

// Use the production UMD modules directly in a classic worker. No npm server is needed.
tasks.register<Sync>("localDist") {
    dependsOn("jsProductionExecutableCompileSync")
    from("src/jsMain/resources")
    from(layout.buildDirectory.dir("compileSync/js/main/productionExecutable/kotlin")) {
        include("*.js")
        into("engine")
    }
    val output = layout.buildDirectory.dir("local")
    into(output)
    doLast {
        // Generate the worker from the exact distribution, including Kotlin/JS dependencies.
        val root = output.get().asFile
        val worker = root.resolve("sw.js")
        val assets = root.walkTopDown().filter { it.isFile && !it.name.startsWith("_") && it != worker }
            .map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update(worker.readBytes())
        for (path in assets) {
            hash.update(path.toByteArray())
            hash.update(root.resolve(path).readBytes())
        }
        val version = hash.digest().take(12).joinToString("") { "%02x".format(it) }
        val urls = assets.joinToString { if (it == "index.html") "'./'" else "'./$it'" }
        worker.writeText(worker.readText().replace("__VERSION__", version).replace("__ASSETS__", urls))
    }
}

// Keep the experimental decoder out of the published worker and localDist.
if (providers.gradleProperty("casioStream").orNull == "true") {
    kotlin.sourceSets.getByName("jsMain").kotlin.srcDir("src/c2Main/kotlin")
    tasks.named("localDist") { enabled = false }
    tasks.register<Sync>("streamDist") {
        dependsOn("jsProductionExecutableCompileSync")
        from(layout.buildDirectory.dir("compileSync/js/main/productionExecutable/kotlin")) {
            include("*.js")
        }
        from("src/c2Main/stream.mjs")
        into(layout.buildDirectory.dir("stream"))
    }
}
