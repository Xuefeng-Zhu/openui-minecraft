import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.fabric.loom)
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    explicitApi()
    jvmToolchain(libs.versions.java.get().toInt())
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    minecraft(libs.minecraft)
    implementation(libs.fabric.loader)
    implementation(libs.fabric.api)
    implementation(libs.fabric.kotlin)
    implementation(project(":openui-runtime"))
    include(project(":openui-runtime"))
    include(project(":openui-lang"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.processResources {
    val metadata = mapOf(
        "version" to project.version,
        "minecraft" to libs.versions.minecraft.get(),
        "loader" to libs.versions.fabric.loader.get(),
        "fabricApi" to libs.versions.fabric.api.get(),
        "fabricKotlin" to libs.versions.fabric.kotlin.get(),
        "java" to libs.versions.java.get(),
    )
    inputs.properties(metadata)
    filesMatching("fabric.mod.json") {
        expand(metadata)
    }
}

tasks.test {
    useJUnitPlatform()
}

fabricApi.configureTests {
    createSourceSet = true
    modId = "openui-client-test"
    enableGameTests = false
    enableClientGameTests = true
}

val clientTestOptions = layout.buildDirectory.file("run/clientGameTest/options.txt")
tasks.named("runClientGameTest") {
    doFirst {
        // Loom clears the test run directory before each run.
        val options = clientTestOptions.get().asFile
        options.parentFile.mkdirs()
        options.writeText("preferredGraphicsBackend:\"opengl\"\n")
    }
}
