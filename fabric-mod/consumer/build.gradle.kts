plugins {
    alias(libs.plugins.fabric.loom)
}

repositories {
    mavenCentral()
}

dependencies {
    minecraft(libs.minecraft)
    implementation(libs.fabric.loader)
    implementation(libs.fabric.api)
    implementation(libs.fabric.kotlin)
    implementation(files("libs/openui.jar"))
}

fabricApi.configureTests {
    createSourceSet = true
    modId = "openui-client-test"
    enableGameTests = false
    enableClientGameTests = true
}

loom.runs.named("clientGameTest") {
    programArguments.addAll("--graphicsBackend", "opengl")
    systemProperties.put("fabric.noGui", "true")
}
