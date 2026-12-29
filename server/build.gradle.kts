import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}
java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }
application { mainClass = "io.theficos.usuals.relay.MainKt" }
dependencies {
    implementation(project(":sync"))
    implementation(project(":llm"))
    implementation(project(":core:parse"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.tink)
    implementation(libs.relay.ktor.core)
    implementation(libs.relay.ktor.netty)
    implementation(libs.relay.ktor.statuspages)
    // Same Ktor release as the catalog's server modules; gzips the two large list responses.
    implementation("io.ktor:ktor-server-compression-jvm:${libs.versions.ktor.get()}")
    implementation(libs.relay.pgjdbc)
    implementation(libs.relay.hikari)
    implementation(libs.relay.mail)
    testImplementation(libs.relay.ktor.test)
    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
subprojects {
    // Both compiler versions share source, never outputs or incremental caches.
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("shared/" + path.replace(':', '_')))
}
allprojects {
    dependencyLocking {
        lockAllConfigurations()
        lockFile.set(rootProject.file("locks/" + path.replace(':', '_').ifEmpty { "relay" } + ".lockfile"))
    }
    tasks.withType<Test>().configureEach {
        // Results belong to the current disposable PostgreSQL instance.
        outputs.doNotCacheIf("Fresh test database") { true }
        maxParallelForks = 1
        systemProperty("usuals.scaleProfile", providers.gradleProperty("scaleProfile").orElse("false").get())
    }
}

// Explicit synthetic fixture, isolated from all production startup paths.
tasks.register<JavaExec>("browserPreview") {
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.theficos.usuals.relay.BrowserPreviewFixture")
    jvmArgs("-Xmx512m")
    doFirst {
        args(requireNotNull(providers.gradleProperty("previewPort").orNull),
            requireNotNull(providers.gradleProperty("previewOutput").orNull))
        providers.gradleProperty("previewModelOrigin").orNull?.let { args(it) }
    }
}


// Ship only the self-contained browser runtime, never test fixtures or sources of secrets.
val stageWebAssets by tasks.registering(Sync::class) {
    from("../web") { include("index.html", "assets/**", "src/**", "locales/**") }
    inputs.dir("../core/parse/src/main/resources/input-language")
    into(layout.buildDirectory.dir("generated/web-resources/web"))
    doLast {
        val codes = rootProject.file("../web/locales").listFiles().orEmpty()
            .filter { it.extension == "json" }.map { it.nameWithoutExtension }.sorted()
        check("en" in codes && codes.all { Regex("[a-z]{2,3}(?:-[A-Z]{2})?").matches(it) }) { "invalid_web_locales" }
        destinationDir.resolve("locales.json").writeText(codes.joinToString(",", "[", "]") { "\"$it\"" } + "\n")
        fun quote(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
        val names = codes.map { code ->
            // Native labels are build metadata. A missing runtime catalog cannot break the picker.
            val text = rootProject.file("../web/locales/$code.json").readText()
            val name = Regex("\"nativeName\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\")").find(text)?.groupValues?.get(1)
                ?: error("missing_native_name:$code")
            "{\"code\":" + quote(code) + ",\"nativeName\":" + name + "}"
        }
        destinationDir.resolve("locale-inventory.json").writeText(names.joinToString(",", "[", "]") + "\n")
        val keys = listOf("ingredient-headings", "ignored-recipe-headings", "numbers", "multipliers", "units", "recipe-measures", "phrases",
            "connectors", "product-joiners", "noise", "closing-noise", "partitives", "articles", "conjunctions", "non-names", "note-markers")
        // Packs in file order, as InputLanguages loads them, so merged words keep the app's precedence.
        val packs = fileTree("../core/parse/src/main/resources/input-language") { include("*.properties") }.files.sorted().map { file ->
            val values = Properties().apply { file.reader(Charsets.UTF_8).use { load(it) } }
            (keys + values.stringPropertyNames().filter { it.startsWith("category.") }.sorted())
                .joinToString(",", "{", "}") { quote(it) + ":" + quote(values.getProperty(it, "")) }
        }
        destinationDir.resolve("assets/input-language.json").writeText(packs.joinToString(",", "[", "]") + "\n")
        // Preload what app.mjs imports, directly or not, so the browser fetches it in one round trip and not one per layer.
        val modules = linkedSetOf(destinationDir.resolve("src/app.mjs"))
        val pending = ArrayDeque(modules)
        while (pending.isNotEmpty()) pending.removeFirst().let { file ->
            Regex("""from\s*"(\.[^"]+)"""").findAll(file.readText()).map { file.parentFile.resolve(it.groupValues[1]).normalize() }
                .filter(modules::add).forEach(pending::add)
        }
        val index = destinationDir.resolve("index.html")
        index.writeText(index.readText().replace("  </head>", modules.joinToString("") {
            "    <link rel=\"modulepreload\" href=\"/${it.relativeTo(destinationDir).invariantSeparatorsPath}\" />\n"
        } + "  </head>"))
    }
}
sourceSets.main { resources.srcDir(layout.buildDirectory.dir("generated/web-resources")) }
tasks.processResources { dependsOn(stageWebAssets) }

val webTest by tasks.registering(Exec::class) {
    workingDir(rootProject.file(".."))
    doFirst {
        val tests = fileTree("../web/test") { include("*.test.mjs") }.files.sorted()
        check(tests.isNotEmpty()) { "missing_web_tests" }
        commandLine(listOf("node", "--test") + tests.map { it.absolutePath })
    }
}
tasks.check { dependsOn(webTest) }
