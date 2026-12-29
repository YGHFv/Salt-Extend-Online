plugins {
    `java-library`
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(17))
}

tasks.register<JavaExec>("contractTest") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.yghfv.saltneri.core.CoreContractTest")
}

tasks.test {
    // Core contract tests run through the JavaExec entry point above.
    failOnNoDiscoveredTests.set(false)
}

tasks.check {
    dependsOn("contractTest")
}
