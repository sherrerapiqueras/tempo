plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.hilt)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.kover)
    alias(libs.plugins.detekt)
    alias(libs.plugins.android.screenshot)
    alias(libs.plugins.androidx.baselineprofile)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.files("detekt.yml"))
    basePath.set(rootProject.projectDir)
    baseline = file("detekt-baseline.xml")
    parallel = true
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kover {
    reports {
        filters {
            excludes {
                androidGeneratedClasses()
                classes(
                    // Data-layer non-logic
                    "com.mandrecode.tempo.*.model.*",
                    "com.mandrecode.tempo.*.entity.*",
                    "com.mandrecode.tempo.core.di.*",
                    "com.mandrecode.tempo.core.data.local.*",
                    // Presentation / Compose UI (tested via instrumented tests)
                    "com.mandrecode.tempo.features.*.presentation.*Content*",
                    "com.mandrecode.tempo.features.*.presentation.*Screen*",
                    "com.mandrecode.tempo.features.*.presentation.*Contract*",
                    "com.mandrecode.tempo.features.*.presentation.*Components*",
                    "com.mandrecode.tempo.features.settings.presentation.CompletedTaskRetentionSection*",
                    "com.mandrecode.tempo.features.settings.presentation.RemindersSection*",
                    "com.mandrecode.tempo.features.settings.presentation.FocusSection*",
                    "com.mandrecode.tempo.features.settings.presentation.VacationModeSection*",
                    "com.mandrecode.tempo.features.settings.presentation.BackupSection*",
                    "com.mandrecode.tempo.features.settings.presentation.ImportModeDialog*",
                    "com.mandrecode.tempo.features.*.presentation.*ExternalActions*",
                    "com.mandrecode.tempo.features.focus.presentation.FocusEditors*",
                    // Split out of OnboardingContent / SettingsScreen / CloudAccountContent when
                    // they outgrew the detekt function limit. Same Compose UI / Android clipboard
                    // helpers as the *Content* and *Screen* lines above — only the file name changed.
                    "com.mandrecode.tempo.features.onboarding.presentation.OnboardingEducationPages*",
                    "com.mandrecode.tempo.features.settings.presentation.SettingsPageScaffold*",
                    "com.mandrecode.tempo.features.cloud.presentation.CloudAccountFormatters*",
                    "com.mandrecode.tempo.*.presentation.*Content*",
                    "com.mandrecode.tempo.*.presentation.*Screen*",
                    "com.mandrecode.tempo.*.presentation.*Contract*",
                    "com.mandrecode.tempo.*.presentation.components.*",
                    "com.mandrecode.tempo.core.ui.components.*",
                    "com.mandrecode.tempo.core.ui.navigation.*",
                    "com.mandrecode.tempo.core.ui.theme.*",
                    // Compose UI with no logic of its own, covered by the sheets' instrumented tests.
                    "com.mandrecode.tempo.core.ui.editor.EditorTextFields*",
                    "com.mandrecode.tempo.core.ui.editor.EditorSheetLayout*",
                    "com.mandrecode.tempo.core.ui.editor.EditorSlideContainer*",
                    "com.mandrecode.tempo.core.ui.editor.EditorBackHandlerKt*",
                    // Glass material: Modifier.Node drawing (GraphicsLayer, RenderEffect) and dialog
                    // window blur. Rendering only, like the theme and components above; verified on
                    // device and by the screenshot references, not unit-testable on the JVM.
                    "com.mandrecode.tempo.core.ui.glass.*",
                    // Android entry points & broadcast receivers
                    "com.mandrecode.tempo.MainActivity",
                    "com.mandrecode.tempo.TempoApp",
                    "com.mandrecode.tempo.infrastructure.reminders.receivers.*",
                    // Today widget (openspec: home-screen-widget): Glance UI, its action callback, its
                    // Hilt entry point and its updater — RemoteViews, AppWidgetManager and Glance
                    // glue. What it shows comes from WidgetDay.from, which is unit-tested.
                    "com.mandrecode.tempo.features.widget.presentation.QuickAddTaskWidgetReceiver*",
                    "com.mandrecode.tempo.features.widget.presentation.TodayWidget*",
                    "com.mandrecode.tempo.features.widget.presentation.ToggleTaskFromWidgetAction*",
                    "com.mandrecode.tempo.features.widget.presentation.TempoGlanceColorScheme*",
                    // Compose-generated classes & previews
                    "*ComposableSingletons*",
                    "*Previews*",
                    // Hilt/Dagger generated classes
                    "hilt_aggregated_deps.*",
                    "dagger.hilt.internal.aggregatedroot.codegen.*",
                    "*_Factory",
                    "*_Factory$*",
                    "*_MembersInjector",
                    "*_HiltModules*",
                    "*_LazyMapKey",
                    "*_ProvideFactory",
                    // Android-dependent classes (require Context/SDK, not unit-testable)
                    "com.mandrecode.tempo.infrastructure.permissions.*",
                    "com.mandrecode.tempo.infrastructure.reminders.scheduler.android.*",
                    // Focus-session alarm scheduler and its end-of-session receiver: the same
                    // AlarmManager/NotificationManager/PendingIntent shape as the reminder
                    // scheduler and receivers excluded above, for the same reason. The session's
                    // own logic — timing, banking, reconciliation — lives in FocusSessionUseCases
                    // and FocusSession, both of which are unit-tested.
                    "com.mandrecode.tempo.infrastructure.focus.*",
                    // Task attachment file store: ContentResolver, File and FileProvider only. The
                    // rules around it (size cap, sharing, pruning) live in TaskAttachmentRepositoryImpl,
                    // which is unit-tested against a fake store.
                    "com.mandrecode.tempo.infrastructure.attachments.*",
                    // Notification builder: NotificationManager/PendingIntent only, was previously
                    // inlined in the (excluded) TaskReminderReceiver.
                    "com.mandrecode.tempo.infrastructure.notifications.TaskReminderNotifier*",
                    // Cloud account (#290, #291, #292): AndroidKeyStore KeyGenParameterSpec, Play Services
                    // Block Store, and Credential Manager IPC glue only; store rotation, E2EE gating,
                    // serialization, linking/merge, and fail-closed rules are unit-tested.
                    "com.mandrecode.tempo.infrastructure.cloud.AndroidCloudKeyProvider*",
                    "com.mandrecode.tempo.infrastructure.cloud.PlayServicesBlockStoreGateway*",
                    "com.mandrecode.tempo.infrastructure.cloud.CredentialManagerGoogleSignInGateway*",
                    "com.mandrecode.tempo.core.ui.util.AnimationUtils*",
                    "com.mandrecode.tempo.core.ui.util.FrozenState*",
                    "com.mandrecode.tempo.util.AppVersionProviderImpl",
                    "com.mandrecode.tempo.util.DataMode",
                    "com.mandrecode.tempo.util.DateTimeFormatter*",
                    // Debug-only feature flags screen (src/debug): never in a release build.
                    "com.mandrecode.tempo.debug.*",
                    // Preview parameter providers (Compose tooling, not runtime)
                    "*PreviewParameterProvider*",
                    "*PreviewFixtures*",
                )
            }
        }

        verify {
            rule {
                bound {
                    minValue = 82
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

abstract class VerifyPackageCoverageTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val reportFile: RegularFileProperty

    @get:Input
    abstract val packagePrefixes: ListProperty<String>

    @get:Input
    abstract val minLinePercent: Property<Int>

    @get:Input
    abstract val minBranchPercent: Property<Int>

    @TaskAction
    fun verify() {
        val doc =
            javax.xml.parsers.DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(reportFile.get().asFile)
        val prefixes = packagePrefixes.get()
        var lineCovered = 0L
        var lineTotal = 0L
        var branchCovered = 0L
        var branchTotal = 0L
        val packages = doc.getElementsByTagName("package")
        for (i in 0 until packages.length) {
            val pkg = packages.item(i) as org.w3c.dom.Element
            val name = pkg.getAttribute("name")
            if (prefixes.any { name == it || name.startsWith("$it/") }) {
                val children = pkg.childNodes
                for (j in 0 until children.length) {
                    val node = children.item(j)
                    if (node is org.w3c.dom.Element && node.tagName == "counter") {
                        val covered = node.getAttribute("covered").toLong()
                        val missed = node.getAttribute("missed").toLong()
                        when (node.getAttribute("type")) {
                            "LINE" -> {
                                lineCovered += covered
                                lineTotal += covered + missed
                            }

                            "BRANCH" -> {
                                branchCovered += covered
                                branchTotal += covered + missed
                            }
                        }
                    }
                }
            }
        }
        if (lineTotal == 0L || branchTotal == 0L) {
            throw GradleException(
                "No coverage counters found for packages $prefixes in ${reportFile.get().asFile}",
            )
        }
        val linePct = 100.0 * lineCovered / lineTotal
        val branchPct = 100.0 * branchCovered / branchTotal
        val minLine = minLinePercent.get()
        val minBranch = minBranchPercent.get()
        if (linePct < minLine || branchPct < minBranch) {
            val formattedLine = "%.2f".format(linePct)
            val formattedBranch = "%.2f".format(branchPct)
            throw GradleException(
                "Sync engine coverage below threshold: " +
                    "LINE=$formattedLine% (min $minLine%), " +
                    "BRANCH=$formattedBranch% (min $minBranch%)",
            )
        }
        logger.lifecycle(
            "Sync engine coverage verified: LINE=%.2f%% (%d/%d), BRANCH=%.2f%% (%d/%d)".format(
                linePct,
                lineCovered,
                lineTotal,
                branchPct,
                branchCovered,
                branchTotal,
            ),
        )
    }
}

val verifySyncCoverage =
    tasks.register<VerifyPackageCoverageTask>("verifySyncCoverage") {
        group = "verification"
        description = "Verifies line and branch coverage thresholds for the sync engine packages."
        dependsOn("koverXmlReportDebug")
        reportFile.set(layout.buildDirectory.file("reports/kover/reportDebug.xml"))
        packagePrefixes.set(
            listOf(
                "com/mandrecode/tempo/features/sync",
                "com/mandrecode/tempo/infrastructure/sync",
            ),
        )
        minLinePercent.set(90)
        minBranchPercent.set(75)
    }

tasks.configureEach {
    if (name == "koverVerifyDebug") {
        dependsOn(verifySyncCoverage)
    }
}

val appVersionName: String = rootProject.file("version.txt").readText().trim()
val versionParts = appVersionName.split(".")

if (versionParts.size != 3) {
    throw GradleException("version.txt must contain a version in format X.Y.Z, but found '$appVersionName'")
}

val major =
    versionParts[0].toIntOrNull()
        ?: throw GradleException("Invalid major version: ${versionParts[0]}")
val minor =
    versionParts[1].toIntOrNull()
        ?: throw GradleException("Invalid minor version: ${versionParts[1]}")
val patch =
    versionParts[2].toIntOrNull()
        ?: throw GradleException("Invalid patch version: ${versionParts[2]}")

// Deterministic version code derived from the semantic version.
// Monotonically increasing for Google Play ordering.
val calculatedVersionCode =
    major.toLong() * 1_000_000L +
        minor.toLong() * 1_000L +
        patch.toLong()

if (calculatedVersionCode > Int.MAX_VALUE.toLong()) {
    throw GradleException(
        "Version code $calculatedVersionCode exceeds ${Int.MAX_VALUE}. " +
            "Adjust version.txt (max ~2147.483.647).",
    )
}

val appVersionCode: Int = calculatedVersionCode.toInt()

// Feature flags: every FeatureFlag (core/domain/model/FeatureFlag.kt) with its value in debug and
// release builds. Override one for a single build with -Ptempo.flag.<NAME>=true|false, e.g.
// `./gradlew assembleRelease -Ptempo.flag.CLOUD_ACCOUNT=true`. When a flag is on in release for
// good, delete it here, in FeatureFlag and its "off" code (AGENTS.md, "Feature flags").
data class FeatureFlagValues(
    val debug: Boolean,
    val release: Boolean,
)

val featureFlags =
    mapOf(
        // Hidden in release until milestone #274 cloud collaboration ships.
        "CLOUD_ACCOUNT" to FeatureFlagValues(debug = true, release = false),
    )

fun apiBaseUrlValue(defaultValue: String): String {
    val raw = providers.gradleProperty("tempo.apiBaseUrl").orNull?.trim() ?: defaultValue
    val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

fun googleWebClientIdValue(): String {
    val raw =
        providers
            .gradleProperty("tempo.googleWebClientId")
            .orNull
            ?.trim()
            .orEmpty()
    val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

fun inviteLinkHostValue(): String {
    val host =
        providers
            .gradleProperty("tempo.inviteLinkHost")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "tempo.mandrecode.com"
    val invalidChars = listOf(" ", "\t", "\n", "\r", "/", ":", "?", "#", "\"", "\\")
    if (invalidChars.any { host.contains(it) }) {
        throw GradleException(
            "Invalid tempo.inviteLinkHost '$host'; expected a bare hostname without scheme, port, path, or whitespace",
        )
    }
    return host
}

val releaseApiBaseUrl = providers.gradleProperty("tempo.apiBaseUrl").map { it.trim() }.orElse("")
val validateReleaseApiBaseUrl =
    tasks.register("validateReleaseApiBaseUrl") {
        val apiBaseUrl = releaseApiBaseUrl
        doLast {
            val value = apiBaseUrl.get()
            if (value.isNotEmpty() && !value.startsWith("https://", ignoreCase = true)) {
                throw GradleException(
                    "Release tempo.apiBaseUrl must start with https://, but found '$value'",
                )
            }
        }
    }
tasks.matching { it.name == "preReleaseBuild" || it.name == "generateReleaseBuildConfig" }.configureEach {
    dependsOn(validateReleaseApiBaseUrl)
}

fun featureFlagValue(
    name: String,
    buildValue: Boolean,
): String =
    (
        providers
            .gradleProperty("tempo.flag.$name")
            .orNull
            ?.toBooleanStrict() ?: buildValue
    ).toString()

val appCommitSha =
    providers
        .environmentVariable("GITHUB_SHA")
        .map { value ->
            value
                .trim()
                .takeIf { it.matches(Regex("[0-9a-fA-F]{7,40}")) }
                ?.take(7)
                .orEmpty()
        }.getOrElse("")

configure<com.android.build.api.dsl.ApplicationExtension> {
    namespace = "com.mandrecode.tempo"
    // The latest stable SDK, 37.2. Compose 1.13 (BOM 2026.11.01) needs at least the 37.1 minor SDK.
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "com.mandrecode.tempo"
        minSdk = 24
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName

        buildConfigField(
            "String",
            "FEEDBACK_FORM_URL",
            "\"https://docs.google.com/forms/d/e/1FAIpQLSciCv8egchpVXvw9e9jfOVLj1YFrktpULWyOM-Cmq1JW9g24A/viewform?usp=pp_url\"",
        )
        buildConfigField("String", "FEEDBACK_VERSION_ENTRY", "\"entry.863266237\"")
        buildConfigField("String", "SOURCE_CODE_URL", "\"https://github.com/sherrerapiqueras/tempo\"")
        buildConfigField(
            "String",
            "PRIVACY_POLICY_URL",
            "\"https://github.com/sherrerapiqueras/tempo/blob/main/docs/PRIVACY_POLICY.md\"",
        )
        buildConfigField("String", "COMMIT_SHA", "\"$appCommitSha\"")
        buildConfigField("String", "TEMPO_GOOGLE_WEB_CLIENT_ID", googleWebClientIdValue())
        manifestPlaceholders["inviteLinkHost"] = inviteLinkHostValue()
        buildConfigField("String", "INVITE_LINK_HOST", "\"${inviteLinkHostValue()}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        localeFilters += listOf("en", "es")
    }

    signingConfigs {
        if (System.getenv("KEYSTORE_FILE") != null) {
            create("release") {
                storeFile = file(System.getenv("KEYSTORE_FILE")!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            featureFlags.forEach { (name, values) ->
                buildConfigField("boolean", "FLAG_$name", featureFlagValue(name, values.debug))
            }
            buildConfigField("String", "TEMPO_API_BASE_URL", apiBaseUrlValue("http://10.0.2.2:8080"))
        }
        release {
            featureFlags.forEach { (name, values) ->
                buildConfigField("boolean", "FLAG_$name", featureFlagValue(name, values.release))
            }
            buildConfigField("String", "TEMPO_API_BASE_URL", apiBaseUrlValue(""))
            isMinifyEnabled = true
            isShrinkResources = true
            ndk {
                debugSymbolLevel = "FULL"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
    }

    bundle {
        language {
            enableSplit = false
        }
        density {
            enableSplit = true
        }
        abi {
            enableSplit = true
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    sourceSets {
        getByName("androidTest").assets.srcDirs("$projectDir/schemas")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    testOptions {
        animationsDisabled = true
    }
    // Compose Preview screenshot testing. The plugin requires the opt-in both here and as
    // `android.experimental.enableScreenshotTest` in gradle.properties.
    experimentalProperties["android.experimental.enableScreenshotTest"] = true
    lint {
        // Translation parity is enforced for all translatable string resources:
        // every translatable resource in values/ MUST have a matching
        // translation in every values-<locale>/, and vice versa. CI runs
        // `./gradlew lintDebug` and fails on these issues.
        error += listOf("MissingTranslation", "ExtraTranslation")
        abortOnError = true
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("tempo.openapi.specPath", rootProject.file("api/openapi.yaml").absolutePath)
}

baselineProfile {
    dexLayoutOptimization = true
}

dependencies {
    ktlintRuleset(libs.compose.rules.ktlint)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":benchmark"))
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material3.adaptive)
    implementation(libs.androidx.material.icons.core)

    implementation(libs.androidx.room.common)
    implementation(libs.androidx.room.ktx)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.android.hilt)
    compileOnly(libs.error.prone.annotations)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // Navigation 3 dependencies
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.play.services.auth.blockstore)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    ksp(libs.android.hilt.compiler)
    // Hilt 2.61 pulls kotlin-metadata-jvm 2.3.x, which only reads metadata up to 2.4.0.
    // Keep it aligned with the Kotlin version until Hilt ships a 2.5-compatible metadata library.
    ksp(libs.kotlin.metadata.jvm)
    ksp(libs.androidx.room.compiler)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(project(":contract-test-support"))
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.truth)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.collections.immutable)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.mockk.android)
    androidTestImplementation(libs.mockk.agent)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    screenshotTestImplementation(platform(libs.androidx.compose.bom))
    screenshotTestImplementation(libs.androidx.ui.tooling)
    screenshotTestImplementation(libs.kotlinx.collections.immutable)
    // Supplies @PreviewTest, which marks which previews get a committed reference image.
    screenshotTestImplementation(libs.screenshot.validation.api)
}
