import java.util.Properties

plugins {
    `java-library`
    kotlin("jvm") version "2.4.0"
    kotlin("plugin.compose") version "2.4.0"
    id("com.xuncorp.spw.workshop") version "0.1.0-dev22"
}

val experimentalAdapter = providers.gradleProperty("experimentalHostAdapter").orNull == "true"
val pluginMetadata = Properties().apply {
    rootProject.file("plugin.properties").inputStream().use { load(it) }
}
sourceSets.main {
    resources.exclude("preference_config*.json")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

val hostComposeMetadata = configurations.create("hostComposeMetadata") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    implementation(project(":core"))
    compileOnly("com.github.Moriafly:spw-workshop-api:0.1.0-dev22")
    testCompileOnly("com.github.Moriafly:spw-workshop-api:0.1.0-dev22")
    annotationProcessor("com.github.Moriafly:spw-workshop-api:0.1.0-dev22")
    add(hostComposeMetadata.name, "org.jetbrains.compose.foundation:foundation-desktop:1.10.3")
    add(hostComposeMetadata.name, "androidx.compose.runtime:runtime-desktop:1.10.5")
    providers.gradleProperty("saltHostPackage").orNull?.let {
        compileOnly(files(it))
        testCompileOnly(files(it))
        testRuntimeOnly(files(it))
    }
}

kotlin { jvmToolchain(25) }
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin") {
    // Match the local build: read the pinned Compose metadata before the host classes.
    libraries.setFrom(
        hostComposeMetadata,
        providers.gradleProperty("saltHostPackage").map { file(it) },
        sourceSets.main.get().compileClasspath
    )
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    doFirst {
        require(providers.gradleProperty("saltHostPackage").isPresent) {
            "Native UI compilation needs -PsaltHostPackage=<actual Salt host classpath archive>; no host classes are bundled."
        }
    }
}

val contractMatrix = groovy.json.JsonSlurper().parse(rootProject.file("scripts/contract-tests.json")) as Map<*, *>
tasks.test {
    // Contract tests are registered as JavaExec tasks from the matrix.
    failOnNoDiscoveredTests.set(false)
}
(contractMatrix["tests"] as List<*>).forEach { value ->
    val entry = value as Map<*, *>
    val testClass = entry["class"] as String
    val taskName = testClass.substringAfterLast('.').replaceFirstChar { it.lowercase() }
    tasks.register<JavaExec>(taskName) {
        dependsOn(tasks.testClasses)
        classpath = sourceSets.test.get().runtimeClasspath
        mainClass.set(testClass)
        val tempFiles = layout.buildDirectory.dir("contract-tmp/$taskName")
        doFirst { tempFiles.get().asFile.mkdirs() }
        val hostProfile = tempFiles.get().asFile.resolve("host-profile")
        doFirst { hostProfile.mkdirs() }
        environment("APPDATA", hostProfile.absolutePath)
        environment("LOCALAPPDATA", hostProfile.absolutePath)
        jvmArgs("-Duser.home=" + hostProfile.absolutePath)
        jvmArgs("-Dfile.encoding=UTF-8", "-Djava.io.tmpdir=" + tempFiles.get().asFile.absolutePath)
        // Screen/Robot fixtures are only enabled by the explicit local PowerShell switch.
        jvmArgs("-Dsalt.test.interactiveDesktop=false")
        if (entry["baseOnly"] == true) jvmArgs("--limit-modules=java.base")
        else {
            jvmArgs("--enable-native-access=ALL-UNNAMED")
            providers.gradleProperty("saltHostPackage").orNull?.let {
                val appDirectory = file(it).parentFile
                jvmArgs(
                    "-Djava.library.path=" + appDirectory.resolve("../runtime/bin").normalize().absolutePath,
                    "-Dskiko.library.path=" + appDirectory.absolutePath
                )
            }
        }
    }
    tasks.check { dependsOn(taskName) }
}

tasks.register<Exec>("verifyQrVendor") {
    commandLine("python", rootProject.file("scripts/verify-vendor.py").absolutePath)
}
tasks.register<Exec>("verifyProject") {
    commandLine("python", rootProject.file("scripts/verify-project.py").absolutePath)
}
tasks.compileJava {
    dependsOn("verifyQrVendor", "verifyProject")
    // The checked-in extension index is shared with the offline local build.
    options.compilerArgs.add("-proc:none")
}

tasks.processResources {
    from("src/main/resources/" + if (experimentalAdapter) "preference_config_experimental.json" else "preference_config.json") {
        rename { "preference_config.json" }
    }
    from(rootProject.files("licenses/MineRadio-GPL-3.0.txt")) { into("META-INF/licenses") }
    from(rootProject.files("LICENSE", "THIRD_PARTY_NOTICES.md")) {
        into("META-INF/licenses")
    }
    from(rootProject.files("licenses/QR-Code-generator-MIT.txt")) { into("META-INF/licenses") }
    from(rootProject.files("licenses/Kotlin-Compose-Apache-2.0.txt")) { into("META-INF/licenses") }
    from(rootProject.files("licenses/Simple-Icons-CC0.txt")) { into("META-INF/licenses") }
    from(rootProject.files("licenses/Mygo-Qyin-AGPL-3.0.txt", "licenses/Go-DES-BSD-3-Clause.txt")) { into("META-INF/licenses") }
}

spmod {
    PluginClass = "io.github.yghfv.saltneri.plugin." + if (experimentalAdapter) "ExperimentalPlugin" else "MainPlugin"
    PluginId = pluginMetadata.getProperty("id")
    PluginVersion = pluginMetadata.getProperty(if (experimentalAdapter) "version" else "passiveVersion")
    PluginProvider = pluginMetadata.getProperty("provider")
    PluginName = pluginMetadata.getProperty("name")
    PluginOpenSourceUrl = pluginMetadata.getProperty("openSourceUrl")
    PluginDescription = if (experimentalAdapter) "Native Salt sidebar/catalog/QR UI and explicit playback preview; unverified." else "Passive host preview; online playback is not connected yet."
    PluginPermissions = if (experimentalAdapter) listOf(com.xuncorp.spw.workshop.gradle.PluginPermission.CLASS_TRANSFORM) else emptyList()
    PluginHasConfig = true
}
