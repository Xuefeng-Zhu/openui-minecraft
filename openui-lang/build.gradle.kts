import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    explicitApi()
    jvmToolchain(libs.versions.java.get().toInt())
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        optIn.add("com.openui.lang.OpenUIInternalApi")
        // Keep upstream sources byte-identical while using Fabric's newer Kotlin compiler.
        freeCompilerArgs.add("-Xwarning-level=UNNECESSARY_NOT_NULL_ASSERTION:disabled")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging.events("passed", "skipped", "failed")
    for ((name, env, dir) in listOf(
        Triple("openui.langCore", "OPENUI_LANG_CORE", "lang-core"),
        Triple("openui.reactUi", "OPENUI_REACT_UI", "react-ui"),
    )) {
        val path = providers.gradleProperty(name).orElse(providers.environmentVariable(env))
            .orElse(rootDir.resolve("../openui/packages/$dir").canonicalPath).get()
        systemProperty(name, path)
        inputs.files(fileTree("$path/dist")).withPropertyName("$name.dist").withPathSensitivity(PathSensitivity.RELATIVE)
    }
}
