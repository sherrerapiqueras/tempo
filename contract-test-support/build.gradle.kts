plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(21)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("detekt.yml"))
    basePath.set(rootProject.projectDir)
    parallel = true
}

tasks.test {
    useJUnitPlatform()
    systemProperty("tempo.openapi.specPath", rootProject.file("api/openapi.yaml").absolutePath)
}

dependencies {
    implementation(libs.json.schema.validator)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.truth)
    testRuntimeOnly(libs.junit.platform.launcher)
}
