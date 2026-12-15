plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

dependencies {
    implementation(project(":core"))
    implementation(project(":agent"))
    implementation(platform(libs.ktor.bom))
    implementation(platform(libs.coroutines.bom))
    implementation(platform(libs.serialization.bom))
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.cors)
    implementation(libs.slf4j.api)
    implementation(libs.postgresql)
    implementation(libs.hikari)
    runtimeOnly(libs.logback.classic)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.koog.agents)
    testImplementation(libs.otel.sdk.testing)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass.set("aiagent.app.ApplicationKt")
    applicationName = "ai-agent"
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

tasks.test {
    useJUnitPlatform()
}
