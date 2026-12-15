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
}
