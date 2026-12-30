plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

kotlin {
    jvmToolchain(25)
}

application {
    mainClass.set("com.mandrecode.tempo.backend.MainKt")
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("detekt.yml"))
    basePath.set(rootProject.projectDir)
    parallel = true
}

kover {
    reports {
        filters {
            excludes {
                classes(
                    // Thin Netty server and pre-deploy migration CLI entrypoints;
                    // AppConfig, Application.module, and MigrationCli remain measured.
                    "com.mandrecode.tempo.backend.MainKt",
                    "com.mandrecode.tempo.backend.MainKt$*",
                    "com.mandrecode.tempo.backend.core.db.MigrateMainKt",
                    "com.mandrecode.tempo.backend.core.db.MigrateMainKt$*",
                )
            }
        }

        verify {
            rule {
                bound {
                    minValue = 80
                    coverageUnits = kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE
                }
            }
            rule {
                bound {
                    minValue = 70
                    coverageUnits = kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH
                }
            }
        }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("tempo.openapi.specPath", rootProject.file("api/openapi.yaml").absolutePath)
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.call.id)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.nimbus.jose.jwt)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.logback.classic)
    implementation(libs.logstash.logback.encoder)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.exposed.json)
    implementation(libs.exposed.kotlin.datetime)
    implementation(libs.hikaricp)
    implementation(libs.postgresql)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.database.postgresql)

    testImplementation(project(":contract-test-support"))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.truth)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.junit.platform.launcher)
}
