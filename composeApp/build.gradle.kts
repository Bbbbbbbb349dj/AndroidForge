import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

abstract class GenerateRuntimeConfigsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Optional
    @get:InputFile
    abstract val localPropertiesFile: RegularFileProperty

    @get:Input
    abstract val appVersionName: Property<String>

    @get:Input
    abstract val appVersionCode: Property<Int>

    @get:Input
    abstract val diagnosticGitSha: Property<String>

    @get:Input
    abstract val supabaseUrl: Property<String>

    @get:Input
    abstract val supabaseAnonKey: Property<String>

    @get:Input
    abstract val supabaseFallbackUrl: Property<String>

    @get:Input
    abstract val sentryDsn: Property<String>

    @get:Input
    abstract val sentryEnvironment: Property<String>

    @get:Input
    abstract val tmdbApiKey: Property<String>

    @TaskAction
    fun generate() {
        val props = Properties()
        localPropertiesFile.asFile.orNull?.takeIf { it.exists() }?.inputStream()?.use { props.load(it) }

        val outDir = outputDir.get().asFile
        outDir.resolve("com/nuvio/app/core/network").apply {
            mkdirs()
            resolve("SupabaseConfig.kt").writeText(
                """
                |package com.nuvio.app.core.network
                |
                |object SupabaseConfig {
                |    const val URL = "${supabaseUrl.get()}"
                |    const val ANON_KEY = "${supabaseAnonKey.get()}"
                |    const val FALLBACK_URL = "${supabaseFallbackUrl.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/diagnostics").apply {
            mkdirs()
            resolve("SentryConfig.kt").writeText(
                """
                |package com.nuvio.app.core.diagnostics
                |
                |object SentryConfig {
                |    const val DSN = "${sentryDsn.get()}"
                |    const val ENVIRONMENT = "${sentryEnvironment.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/tmdb").apply {
            mkdirs()
            resolve("TmdbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.tmdb
                |
                |object TmdbConfig {
                |    const val API_KEY = "${tmdbApiKey.get()}"
                |}
                """.trimMargin()
            )
        }

        fun prop(key: String, fallback: String = ""): String =
            props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
                ?: System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallback

        outDir.resolve("com/nuvio/app/features/trakt").apply {
            mkdirs()
            resolve("TraktConfig.kt").writeText(
                """
                |package com.nuvio.app.features.trakt
                |
                |object TraktConfig {
                |    const val CLIENT_ID = "${prop("TRAKT_CLIENT_ID", "4ab0ead6d5510bf39180a5e1dd7b452f5ad700b7794564befdd6bca56e0f7ce4")}" 
                |    const val CLIENT_SECRET = "${prop("TRAKT_CLIENT_SECRET", "64d24f12e4628dcf0dda74a61f2235c086daaf8146384016b6a86c196e419c26")}" 
                |    const val REDIRECT_URI = "${prop("TRAKT_REDIRECT_URI", "nuvio://auth/trakt")}" 
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/simkl").apply {
            mkdirs()
            resolve("SimklConfig.kt").writeText(
                """
                |package com.nuvio.app.features.simkl
                |
                |object SimklConfig {
                |    const val CLIENT_ID = "${prop("SIMKL_CLIENT_ID", "966b70652bf3ebbe46556dde9aa5a88e903790ae448c30b9866584743a6fc39e")}"
                |    const val REDIRECT_URI = "${prop("SIMKL_REDIRECT_URI", "nuvio://auth/simkl")}"
                |    const val APP_NAME = "${prop("SIMKL_APP_NAME", "nuvio")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/mdblist").apply {
            mkdirs()
            resolve("MdbListConfig.kt").writeText(
                """
                |package com.nuvio.app.features.mdblist
                |
                |object MdbListConfig {
                |    const val CLIENT_ID = "${prop("MDBLIST_CLIENT_ID", "xOUwKUPdGEbHif6aKwW2gCxCAvFx7m0Q3jX0ZxXZ")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/player/skip").apply {
            mkdirs()
            resolve("IntroDbConfig.kt").writeText(
                """
                |package com.nuvio.app.features.player.skip
                |
                |object IntroDbConfig {
                |    const val URL = "${prop("INTRODB_API_URL", "https://api.introdb.app/")}" 
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/details").apply {
            mkdirs()
            resolve("ImdbEpisodeRatingsConfig.kt").writeText(
                """
                |package com.nuvio.app.features.details
                |
                |object ImdbEpisodeRatingsConfig {
                |    const val IMDB_RATINGS_API_BASE_URL = "${props.getProperty("IMDB_RATINGS_API_BASE_URL", "")}"
                |    const val IMDB_TAPFRAME_API_BASE_URL = "${props.getProperty("IMDB_TAPFRAME_API_BASE_URL", "")}"
                |    const val OMDB_API_KEY = "${props.getProperty("OMDB_API_KEY", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/debrid").apply {
            mkdirs()
            resolve("PremiumizeConfig.kt").writeText(
                """
                |package com.nuvio.app.features.debrid
                |
                |object PremiumizeConfig {
                |    const val CLIENT_ID = "${props.getProperty("PREMIUMIZE_CLIENT_ID", "")}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/core/build").apply {
            mkdirs()
            resolve("AppVersionConfig.kt").writeText(
                """
                |package com.nuvio.app.core.build
                |
                |object AppVersionConfig {
                |    const val VERSION_NAME = "${appVersionName.get()}"
                |    const val VERSION_CODE = ${appVersionCode.get()}
                |    const val GIT_SHA = "${diagnosticGitSha.get()}"
                |}
                """.trimMargin()
            )
        }

        outDir.resolve("com/nuvio/app/features/settings").apply {
            mkdirs()
            resolve("CommunityConfig.kt").writeText(
                """
                |package com.nuvio.app.features.settings
                |
                |object CommunityConfig {
                |    const val CONTRIBUTIONS_URL = "${props.getProperty("CONTRIBUTIONS_URL", "")}" 
                |    const val SUPPORTERS_WALL_URL = "${props.getProperty("SUPPORTERS_WALL_URL", "https://nuvio.tv/api/supporters/wall")}"
                |    const val DONATIONS_BASE_URL = "${props.getProperty("DONATIONS_BASE_URL", "")}" 
                |    const val DONATIONS_DONATE_URL = "${props.getProperty("DONATIONS_DONATE_URL", "")}" 
                |}
                """.trimMargin()
            )
        }
    }
}

fun readXcconfigValue(file: File, key: String): String? {
    if (!file.exists()) return null
    return file.readLines()
        .asSequence()
        .map(String::trim)
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
        .map { line ->
            val separatorIndex = line.indexOf('=')
            line.substring(0, separatorIndex).trim() to line.substring(separatorIndex + 1).trim()
        }
        .firstOrNull { (entryKey, _) -> entryKey == key }
        ?.second
}

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

val supabaseProps = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}
val appVersionConfigFile = rootProject.file("iosApp/Configuration/Version.xcconfig")
val releaseAppVersionName = providers.gradleProperty("nuvio.app.versionName").orNull
    ?: readXcconfigValue(appVersionConfigFile, "MARKETING_VERSION")
    ?: error("MARKETING_VERSION is missing from ${appVersionConfigFile.path}")
// Hand-ported from upstream e0f7dfc8: the iOS Release link OOMs in
// DevirtualizationAnalysis on the hosted runner (run 41326358016). The sync
// skips this file (protected path), so the upstream fix never landed here.
val iosReleaseDisabledPhases = providers.gradleProperty("nuvio.ios.releaseDisablePhases").orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
val releaseAppVersionCode = readXcconfigValue(appVersionConfigFile, "CURRENT_PROJECT_VERSION")
    ?.toIntOrNull()
    ?: error("CURRENT_PROJECT_VERSION is missing or invalid in ${appVersionConfigFile.path}")
val iosDistribution = (
    providers.gradleProperty("nuvio.ios.distribution").orNull
        ?: System.getenv("NUVIO_IOS_DISTRIBUTION")
        ?: supabaseProps.getProperty("NUVIO_IOS_DISTRIBUTION")
        ?: "appstore"
    ).trim().lowercase()
require(iosDistribution == "appstore" || iosDistribution == "full") {
    "NUVIO_IOS_DISTRIBUTION must be 'appstore' or 'full'."
}
val iosDistributionSourceDir = if (iosDistribution == "full") {
    "src/iosFull/kotlin"
} else {
    "src/iosAppStore/kotlin"
}
val iosFrameworkBundleId = "com.nuvio.media"
val nuvioEngineAppleFramework = rootProject.file("../nuvio-engine/platform/apple/NuvioEngine.xcframework")
val fullCommonSourceDir = project.file("src/fullCommonMain/kotlin")
val generatedRuntimeConfigDir = layout.buildDirectory.dir("generated/runtime-config/kotlin")
val requestedGradleTasks = gradle.startParameter.taskNames.map { taskName ->
    taskName.substringAfterLast(':').lowercase()
}
val requestedAndroidDistributions = requestedGradleTasks.mapNotNull { taskName ->
    when {
        "playstore" in taskName -> "playstore"
        "full" in taskName -> "full"
        else -> null
    }
}.toSet()
require(requestedAndroidDistributions.size <= 1) {
    "Build Android full and playstore distributions separately, or set -Pnuvio.android.distribution=full|playstore."
}
val configuredAndroidDistribution = providers.gradleProperty("nuvio.android.distribution").orNull
    ?: supabaseProps.getProperty("NUVIO_ANDROID_DISTRIBUTION")
val isAmbiguousAndroidPackageTask = requestedGradleTasks.any { taskName ->
    taskName == "build" ||
        taskName.startsWith("assemble") ||
        taskName.startsWith("bundle")
} && requestedAndroidDistributions.isEmpty()
require(configuredAndroidDistribution != null || !isAmbiguousAndroidPackageTask) {
    "Set -Pnuvio.android.distribution=full|playstore for aggregate Android assemble/bundle tasks."
}
val androidDistribution = (
    configuredAndroidDistribution
        ?: requestedAndroidDistributions.singleOrNull()
        ?: "playstore"
    ).trim().lowercase()
require(androidDistribution == "playstore" || androidDistribution == "full") {
    "nuvio.android.distribution must be 'playstore' or 'full'."
}
val androidDistributionSourceDir = if (androidDistribution == "full") {
    "src/androidFull/kotlin"
} else {
    "src/androidPlaystore/kotlin"
}
val runtimeLocalProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun runtimeConfigValue(vararg keys: String, fallback: String = ""): String =
    keys.asSequence()
        .mapNotNull { key ->
            runtimeLocalProperties.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }
                ?: providers.environmentVariable(key).orNull?.trim()?.takeIf { it.isNotBlank() }
        }
        .firstOrNull()
        ?: fallback

val publicNuvioApiUrl = "https://api.nuvio.tv"
val publicNuvioApiKey = "sb_publishable_1Clq8rlTVACkdcZuqr6_AD__xUUC_EN"

fun runtimeConfigBoolean(key: String, default: Boolean): Boolean =
    when (runtimeConfigValue(key).lowercase()) {
        "1", "true", "yes", "y", "on" -> true
        "0", "false", "no", "n", "off" -> false
        else -> default
    }

val generateRuntimeConfigs = tasks.register<GenerateRuntimeConfigsTask>("generateRuntimeConfigs") {
    outputDir.set(generatedRuntimeConfigDir)
    // @Optional permits an unset input, not a configured path to a missing file.
    rootProject.layout.projectDirectory.file("local.properties").takeIf { it.asFile.isFile }?.let {
        localPropertiesFile.set(it)
    }
    appVersionName.set(releaseAppVersionName)
    appVersionCode.set(releaseAppVersionCode)
    diagnosticGitSha.set(providers.environmentVariable("GITHUB_SHA").map { sha ->
        sha.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) } ?: "unknown"
    }.orElse("unknown"))
    supabaseUrl.set(runtimeConfigValue("NUVIO_SUPABASE_URL", "SUPABASE_URL", fallback = publicNuvioApiUrl))
    supabaseAnonKey.set(runtimeConfigValue("NUVIO_SUPABASE_ANON_KEY", "SUPABASE_ANON_KEY", fallback = publicNuvioApiKey))
    supabaseFallbackUrl.set(runtimeConfigValue("NUVIO_SUPABASE_FALLBACK_URL"))
    sentryDsn.set(runtimeConfigValue("SENTRY_DSN"))
    tmdbApiKey.set(runtimeConfigValue("TMDB_API_KEY"))
    sentryEnvironment.set(
        when {
            requestedGradleTasks.any { "benchmark" in it } -> "benchmark"
            requestedGradleTasks.any { "debug" in it } -> "debug"
            else -> "production"
        }
    )
}

tasks.withType<KotlinCompilationTask<*>>().configureEach {
    dependsOn(generateRuntimeConfigs)
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
    if (providers.gradleProperty("nuvio.composeCompilerReports").map(String::toBoolean).getOrElse(false)) {
        reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
        metricsDestination.set(layout.buildDirectory.dir("compose_compiler"))
    }
}

abstract class DownloadAudioSyncRuntimeTask : DefaultTask() {
    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun download() {
        val aar = outputFile.get().asFile
        aar.parentFile.mkdirs()
        val partial = File(aar.path + ".part")
        val url = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v${version.get()}/sherpa-onnx-${version.get()}.aar")
        try {
            url.toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }.getInputStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(partial.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == sha256.get()) { "Checksum mismatch for $url" }
            Files.move(partial.toPath(), aar.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}

// Same pinned speech runtime as NuvioTV. Download only during a build, never at
// configuration time, and verify the upstream release before adding it to the classpath.
val sherpaOnnxVersion = "1.13.8"
val sherpaOnnxSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaOnnxAar = layout.buildDirectory.file("audio-sync/sherpa-onnx-$sherpaOnnxVersion.aar")
val downloadAudioSyncRuntime = tasks.register<DownloadAudioSyncRuntimeTask>("downloadAudioSyncRuntime") {
    version.set(sherpaOnnxVersion)
    sha256.set(sherpaOnnxSha256)
    outputFile.set(sherpaOnnxAar)
}

kotlin {
    android {
        namespace = "com.nuvio.app"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources.enable = true
        withHostTest { isIncludeAndroidResources = true }

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
            moduleName.set("Nuvio_composeApp")
        }
    }
    
    val iosTargets = listOf(
        iosArm64(),
        iosSimulatorArm64()
    )

    iosTargets.forEach { iosTarget ->
        val nuvioEngineSlice = if (iosTarget.name == "iosArm64") {
            "ios-arm64"
        } else {
            "ios-arm64_x86_64-simulator"
        }
        val nuvioEngineSliceDirectory = nuvioEngineAppleFramework.resolve(nuvioEngineSlice)
        iosTarget.compilations.getByName("main") {
            cinterops {
                create("commoncrypto") {
                    defFile(project.file("src/nativeInterop/cinterop/commoncrypto.def"))
                    compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                }
                create("appicon") {
                    defFile(project.file("src/nativeInterop/cinterop/appicon.def"))
                    compilerOpts("-I${project.projectDir}/src/nativeInterop/cinterop")
                }
                if (iosDistribution == "full") {
                    check(nuvioEngineSliceDirectory.resolve("libCNuvioEngine.a").isFile) {
                        "Build the local Nuvio Engine Apple XCFramework before compiling iOS Full."
                    }
                    create("nuvioengine") {
                        defFile(project.file("src/nativeInterop/cinterop/nuvioengine.def"))
                        compilerOpts("-I${nuvioEngineSliceDirectory.resolve("Headers").absolutePath}")
                        extraOpts("-libraryPath", nuvioEngineSliceDirectory.absolutePath)
                    }
                }
                configureEach {
                    extraOpts("-Xccall-mode", "direct")
                }
            }

            if (iosDistribution == "full") {
                defaultSourceSet.kotlin.srcDir(fullCommonSourceDir)
            }
            defaultSourceSet.kotlin.srcDir(project.file(iosDistributionSourceDir))
            defaultSourceSet.dependencies {
                implementation(libs.ktor.client.darwin)
                if (iosDistribution == "full") {
                    implementation(libs.quickjs.kt)
                    implementation(libs.ksoup)
                }
            }
        }

        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=$iosFrameworkBundleId")
            iosReleaseDisabledPhases?.let { phases ->
                if (buildType == org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE) {
                    freeCompilerArgs += listOf("-Xdisable-phases=$phases")
                }
            }

            // Biometric authentication and the profile PIN cache use Apple Security,
            // LocalAuthentication, and CoreFoundation APIs on every iOS distribution.
            linkerOpts(
                "-framework", "Security",
                "-framework", "LocalAuthentication",
                "-framework", "CoreFoundation",
            )
            if (iosDistribution == "full") {
                linkerOpts(
                    "-lc++",
                    "-framework", "SystemConfiguration",
                )
            }
        }

        if (iosTarget.name == "iosSimulatorArm64") {
            val testEntitlements = project.file("src/iosTest/resources/keychain-test.entitlements")
            iosTarget.binaries.withType<TestExecutable>().configureEach {
                linkerOpts("-sectcreate", "__TEXT", "__entitlements", testEntitlements.absolutePath)
                linkTaskProvider.configure { inputs.file(testEntitlements) }
            }
        }
    }
    
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    sourceSets {
        all { languageSettings.optIn("coil3.annotation.ExperimentalCoilApi") }
        matching { it.name.startsWith("ios") }.configureEach {
            languageSettings.optIn("kotlinx.cinterop.BetaInteropApi")
        }
        val commonMain by getting {
            kotlin.srcDir(generatedRuntimeConfigDir)
        }
        androidMain {
            kotlin.srcDir(project.file(androidDistributionSourceDir))
            if (androidDistribution == "full") {
                kotlin.srcDir(fullCommonSourceDir)
            }

            dependencies {
                implementation(files(sherpaOnnxAar).builtBy(downloadAudioSyncRuntime))
                implementation("com.google.re2j:re2j:1.8")
                implementation(libs.compose.uiToolingPreview)
                implementation(libs.androidx.appcompat)
                implementation(libs.androidx.documentfile)
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.core.splashscreen)
                implementation(libs.androidx.work.runtime)
                implementation(libs.androidx.biometric)
                implementation(libs.coil.gif)
                implementation("androidx.recyclerview:recyclerview:1.4.0")
                implementation("com.google.android.material:material:1.12.0")
                implementation("androidx.constraintlayout:constraintlayout:2.2.0")
                implementation("androidx.cardview:cardview:1.0.0")
                implementation("androidx.coordinatorlayout:coordinatorlayout:1.2.0")
                implementation("androidx.preference:preference-ktx:1.2.1")
                implementation("com.squareup.okhttp3:okhttp:4.12.0")
                implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
                implementation("com.google.code.gson:gson:2.11.0")
                implementation("org.tukaani:xz:1.10")
                implementation("me.zhanghai.android.libarchive:library:1.1.7")
                // libass - atlas-based subtitle rendering (from NuvioMedia/nuvio-libass)
                implementation(files("libs/nuvio-libass-release.aar"))
                implementation(libs.ktor.client.okhttp)
                implementation(libs.sentry.android)
                implementation(libs.play.services.cast.framework)
                implementation(libs.androidx.mediarouter)
                implementation(libs.androidx.media3.exoplayer.hls)
                implementation(libs.androidx.media3.exoplayer.dash)
                implementation(libs.androidx.media3.exoplayer.smoothstreaming)
                implementation(libs.androidx.media3.exoplayer.rtsp)
                implementation("androidx.annotation:annotation-experimental:1.3.1")
                implementation("com.google.guava:guava:33.3.1-android")
                implementation(libs.androidx.media3.datasource)
                implementation(libs.androidx.media3.database)
                implementation(libs.androidx.media3.datasource.okhttp)
                implementation(libs.androidx.media3.decoder)
                implementation(libs.androidx.media3.effect)
                implementation("androidx.media3:media3-transformer:1.8.0")
                implementation(libs.androidx.media3.session)
                implementation(libs.androidx.media3.common)
                implementation(libs.androidx.media3.container)
                implementation(libs.androidx.media3.extractor)
                implementation(libs.mpv.android.lib)
                implementation("org.videolan.android:libvlc-all:3.6.5")
                implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("lib-*.aar"))))
                if (androidDistribution == "full") {
                    implementation(files("libs/quickjs-kt-android-1.0.5-nuvio.aar"))
                    implementation(files("libs/cloudstream-runtime-api-4.8.0-3496e5f.aar"))
                    implementation("androidx.annotation:annotation:1.10.0")
                    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
                    implementation("org.jsoup:jsoup:1.22.1")
                    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.8.0")
                    implementation("com.github.Blatzar:NiceHttp:0.4.18")
                    implementation(libs.conscrypt.android)
                    implementation("me.xdrop:fuzzywuzzy:1.4.0")
                    implementation("org.mozilla:rhino:1.8.1")
                    implementation("com.github.albfernandez:juniversalchardet:2.5.0")
                    implementation("com.uwetrottmann.tmdb2:tmdb-java:2.13.0")
                    implementation("dev.whyoleg.cryptography:cryptography-core:0.6.0")
                    implementation("dev.whyoleg.cryptography:cryptography-provider-optimal:0.6.0")
                    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.3") {
                        exclude(group = "org.mozilla", module = "rhino-engine")
                    }
                    implementation(kotlin("reflect"))
                    implementation(libs.ksoup)
                }
            }
        }
        val androidHostTest by getting {
            dependencies {
                implementation("org.robolectric:robolectric:4.16")
                implementation("androidx.compose.ui:ui-test-junit4:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
                implementation("androidx.work:work-testing:${libs.versions.androidx.work.get()}")
                implementation("com.squareup.okhttp3:mockwebserver:5.3.2")
            }
            if (androidDistribution == "full") {
                kotlin.srcDir(project.file("src/androidFullHostTest/kotlin"))
            }
        }
        commonMain.dependencies {
            implementation("io.coil-kt.coil3:coil-compose:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-ktor3:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-network-cache-control:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation("io.coil-kt.coil3:coil-svg:${libs.versions.coil.get()}") {
                exclude(group = "org.jetbrains.skiko", module = "skiko")
            }
            implementation(libs.kyant.backdrop)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.materialRipple)
            implementation(compose.materialIconsExtended)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.savedstate)
            implementation(libs.androidx.savedstate.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.kmpalette.core)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.kermit)
            implementation(libs.supabase.postgrest)
            implementation(libs.supabase.auth)
            implementation(libs.supabase.functions)
            implementation(libs.supabase.storage)
            implementation(libs.supabase.realtime)
            implementation(libs.reorderable)
        }
        // The pinned archive contains obsolete server tests that do not compile against
        // its own APIs. Keep the full suite available; opt into a focused release gate.
        if (providers.gradleProperty("nuvio.testSuite").orNull in setOf("v121", "v122", "v123", "v125", "repair", "interfaceAudit")) {
            named("commonTest") {
                kotlin.include("**/*V121Test.kt", "**/*V122Test.kt", "**/*V123Test.kt", "**/*V125Test.kt", "**/*RepairTest.kt", "**/EnglishSubtitlePolicyTest.kt", "**/CloudStreamNuvioAdapterTest.kt", "**/CloudStreamRepositoryParserTest.kt", "**/CloudStreamPackageInspectorTest.kt", "**/NuvioV119VerificationTest.kt")
            }
            if (providers.gradleProperty("nuvio.testSuite").orNull in setOf("repair", "interfaceAudit")) {
                named("commonTest") {
                    kotlin.include(
                        "**/LibrarySyncReconcilerTest.kt", "**/LibraryDeltaStateTest.kt",
                        "**/LibraryDisplaySettingsTest.kt", "**/SearchHistoryRepositoryTest.kt",
                        "**/ProfileSelectionRoutingTest.kt", "**/SettingsNavigationTest.kt",
                        "**/AppUrlBridgeTest.kt", "**/DownloadQueuePolicyTest.kt",
                        "**/EpisodeDownloadIndexTest.kt", "**/HomeCatalogParserTest.kt",
                        "**/HomeCatalogDefinitionTest.kt", "**/HomeCatalogSectionTest.kt",
                    )
                }
            }
            named("androidHostTest") {
                kotlin.include("**/*V121Test.kt", "**/*V122Test.kt", "**/*V123Test.kt", "**/*V125Test.kt", "**/*RepairTest.kt", "**/AndroidDownloadTransferTest.kt", "**/DownloadsTransferWorkerTest.kt", "**/ThemeSettingsStorageTest.kt", "**/ThemeSettingsRepositoryTest.kt", "**/MpvUserShaderTest.kt")
            }
        }
        if (providers.gradleProperty("nuvio.testSuite").orNull == "interfaceAudit") {
            named("commonTest") {
                kotlin.include(
                    "**/DeviceSessionRegistrationTest.kt", "**/AddonEventsTest.kt", "**/AddonModelsTest.kt",
                    "**/PluginPersistenceTest.kt", "**/PluginContentIdsTest.kt",
                    "**/SubtitleSelectionModelTest.kt", "**/SubtitleAppearanceTest.kt",
                    "**/SubtitleDevicePreferencesTest.kt", "**/PlayerStartupSubtitlesTest.kt",
                )
            }
            named("androidHostTest") {
                kotlin.include(
                    "**/PlayerSubtitleRestoreTest.kt", "**/SubtitleAppearanceStorageTest.kt",
                    "**/AndroidDownloadLifecycleTest.kt", "**/DownloadSubtitlesTest.kt",
                )
            }
        }
        // Native extension host compatibility only; no release assembly or device requirement.
        if (providers.gradleProperty("nuvio.testSuite").orNull == "nativeCloudStream") {
            named("commonTest") {
                kotlin.include("**/CloudStreamNuvioAdapterTest.kt", "**/CloudStreamMatchTest.kt",
                    "**/CloudStreamMemorySafetyTest.kt", "**/CloudStreamPackageInspectorTest.kt",
                    "**/CloudStreamRepositoryParserTest.kt", "**/InvestigationDiagnosticsTest.kt", "**/ObservabilityRuntime372Test.kt")
            }
            named("androidHostTest") { kotlin.include("**/CloudStreamNativeHostAbiTest.kt", "**/CloudStreamNativeSettingsTest.kt", "**/NativeExtensionOwnershipTest.kt", "**/JournalRuntime372Test.kt") }
        }
        // Narrow gate for the user-reported ignored-Range playback regression, not a historical suite.
        if (providers.gradleProperty("nuvio.testSuite").orNull == "rangeCompatibility") {
            named("commonTest") { kotlin.include("**/MediaResponseValidationTest.kt") }
            named("androidHostTest") { kotlin.include("**/MediaResponseValidationIntegrationTest.kt") }
        }
        if (providers.gradleProperty("nuvio.testSuite").orNull == "localPlayback") {
            named("commonTest") { kotlin.include("**/PlaybackStartupProgressTest.kt") }
            named("androidHostTest") { kotlin.include("**/PlaybackAdaptiveLoadControlTest.kt", "**/LocalPlaybackMimeTest.kt") }
        }
        if (providers.gradleProperty("nuvio.testSuite").orNull == "downloadOwnership372") {
            named("commonTest") { kotlin.include("**/DownloadQueuePolicyTest.kt", "**/DownloadExecution336Test.kt") }
            named("androidHostTest") { kotlin.include(
                "**/OfflinePayload372Test.kt", "**/DownloadOwnership372Test.kt", "**/DownloadSubtitleCooldown372Test.kt", "**/BatchWorkspace336Test.kt",
                "**/DownloadRecovery372Test.kt", "**/DownloadPipeline372Test.kt", "**/PersistentDownloadQueueTest.kt",
                "**/CloudStreamBrowserCompatibilityTest.kt", "**/CloudStreamDownloadEngineTest.kt",
                "**/CloudStreamAdaptiveResourcesTest.kt", "**/Media3DownloadEngineTest.kt"
            ) }
        }
        if (providers.gradleProperty("nuvio.testSuite").orNull == "downloadEngineV2") {
            named("commonTest") { kotlin.include("**/DownloadQueuePolicyTest.kt", "**/DownloadExecution336Test.kt", "**/BatchDownloadFiltersTest.kt", "**/BatchScanJobsTest.kt", "**/BatchEpisodeSourceScanTest.kt", "**/BatchPlanProgressTest.kt", "**/BatchSourcePreferenceTest.kt") }
            named("androidHostTest") { kotlin.include("**/CloudStream*Test.kt", "**/Media3DownloadEngineTest.kt", "**/PersistentDownloadQueueTest.kt", "**/BatchWorkspace336Test.kt") }
        }
        if (providers.gradleProperty("nuvio.testSuite").orNull == "batchDownloads") {
            named("commonTest") { kotlin.include("**/MatroskaStartupIndexPolicyTest.kt", "**/BatchDownloadFiltersTest.kt", "**/BatchEpisodeSourceScanTest.kt", "**/BatchSourcePreferenceTest.kt", "**/BatchTargetsV125Test.kt", "**/BatchPlanProgressTest.kt", "**/DownloadQueuePolicyTest.kt", "**/DownloadRecovery335Test.kt", "**/DownloadExecution336Test.kt") }
            named("androidHostTest") { kotlin.include("**/DownloadTransfer335Test.kt", "**/DownloadStall336Test.kt", "**/DownloadNetwork337Test.kt", "**/BatchWorkspace336Test.kt") }
        }
        // Narrow stabilization gate. Opt-in only; default/full test discovery is unchanged.
        if (providers.gradleProperty("nuvio.testSuite").orNull == "playerStability") {
            named("commonTest") {
                kotlin.include(
                    "**/VideoResizeGeometryTest.kt", "**/SubtitleLayoutRegressionTest.kt", "**/PlaybackWarningGateTest.kt",
                    "**/SubtitleAppearanceTest.kt", "**/SubtitleDevicePreferencesTest.kt",
                    "**/StyledSubtitleCuesTest.kt", "**/StyledSubtitleTestSupport.kt",
                )
            }
            named("androidHostTest") {
                kotlin.include("**/SubtitleCuePresenterTest.kt", "**/ThemeSettingsStorageTest.kt", "**/VlcPlaybackUriTest.kt")
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinx.coroutines.get()}")
            implementation("io.ktor:ktor-client-mock:${libs.versions.ktor.get()}")
        }
    }
}

val bootIosTestSimulator by tasks.registering(Exec::class) {
    val device = tasks.named<KotlinNativeSimulatorTest>("iosSimulatorArm64Test").flatMap { it.device }
    commandLine("xcrun", "simctl", "boot")
    argumentProviders.add(CommandLineArgumentProvider { listOf(device.get()) })
    isIgnoreExitValue = true
}

tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    standalone.set(false)
    dependsOn(bootIosTestSimulator)
}

configurations.matching { it.name == "iosMainImplementation" }.configureEach {
    project.dependencies.add(name, libs.ktor.client.darwin)
}

configurations.all {
    exclude(group = "androidx.media3", module = "media3-exoplayer")
    exclude(group = "androidx.media3", module = "media3-ui")
    exclude(group = "androidx.media3", module = "media3-exoplayer-hls")
    exclude(group = "androidx.media3", module = "media3-common")
    exclude(group = "androidx.media3", module = "media3-datasource")
    exclude(group = "androidx.media3", module = "media3-datasource-okhttp")
    exclude(group = "androidx.media3", module = "media3-extractor")
}

// Robolectric resolves SDK images outside Gradle's repositories. Use Maven Central's
// canonical endpoint rather than repo1, whose redirects/TLS can fail on CI runners.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}
