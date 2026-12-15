plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(platform(libs.ktor.bom))
    implementation(platform(libs.coroutines.bom))
    implementation(platform(libs.serialization.bom))
    implementation(libs.koog.agents)
    implementation(libs.kotlin.sdk)
    implementation(libs.ktor.client.cio)
    implementation(libs.otel.sdk)
    implementation(libs.otel.autoconfigure)
    implementation(libs.otel.exporter.logging)
    implementation(libs.otel.exporter.otlp)
}
