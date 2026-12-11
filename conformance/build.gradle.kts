plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(libs.versions.java.get().toInt())
    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.add("com.openui.lang.OpenUIInternalApi")
    }
}

dependencies {
    testImplementation(project(":openui-runtime"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging.events("failed", "skipped")
    testLogging.showStandardStreams = true
}
