import java.util.Properties
import javax.inject.Inject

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
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.sentry.android.gradle)
}

val localProps = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) propsFile.inputStream().use { load(it) }
}
fun envOrLocalProperty(key: String): String? =
    providers.environmentVariable(key).orNull?.trim()?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty(key)?.trim()?.takeIf { it.isNotBlank() }

val keystoreProps = Properties().apply {
    val ksFile = rootProject.file("keystore.properties")
    if (ksFile.exists()) ksFile.inputStream().use { load(it) }
}
fun signingProperty(envKey: String, propKey: String): String? =
    envOrLocalProperty(envKey)
        ?: keystoreProps.getProperty(propKey)?.trim()?.takeIf { it.isNotBlank() }

val defaultKeystore = rootProject.file("keystore/nuvio-enhanced.jks")
val hasDefaultKeystore = defaultKeystore.exists()

val releaseStoreFile = signingProperty("NUVIO_RELEASE_STORE_FILE", "storeFile")
val releaseStorePassword = signingProperty("NUVIO_RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingProperty("NUVIO_RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingProperty("NUVIO_RELEASE_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
val releaseKeystore = releaseStoreFile
    ?.let { path -> File(path).let { if (it.isAbsolute) it else rootProject.file(path) } }
    ?.takeIf { it.isFile }
    ?: if (hasDefaultKeystore) defaultKeystore else null

val sentryAuthToken = envOrLocalProperty("SENTRY_AUTH_TOKEN")
val sentryOrg = envOrLocalProperty("SENTRY_ORG")
val sentryProject = envOrLocalProperty("SENTRY_PROJECT")
val sentryMappingUploadEnabled = sentryAuthToken != null && sentryOrg != null && sentryProject != null
val appVersionConfigFile = rootProject.file("iosApp/Configuration/Version.xcconfig")
val releaseAppVersionName = providers.gradleProperty("nuvio.app.versionName").orNull
    ?: readXcconfigValue(appVersionConfigFile, "MARKETING_VERSION")
    ?: error("MARKETING_VERSION is missing from ${appVersionConfigFile.path}")
val releaseAppVersionCode = readXcconfigValue(appVersionConfigFile, "CURRENT_PROJECT_VERSION")
    ?.toIntOrNull()
    ?: error("CURRENT_PROJECT_VERSION is missing or invalid in ${appVersionConfigFile.path}")
val recoveryApk = providers.gradleProperty("nuvio.recoveryApk").orNull == "true"
// Explicit separate-install build: never re-sign either existing application ID.
val player330Apk = providers.gradleProperty("nuvio.player330Apk").orNull == "true"
require(!(recoveryApk && player330Apk)) { "Choose one separate-install identity" }
val requestedTaskNames = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val downloadTestInstall = providers.gradleProperty("nuvio.downloadTestInstall").orNull == "true"
val performancePreview = providers.gradleProperty("nuvio.performancePreview").orNull == "true"
val buildsPerformancePreview = requestedTaskNames.any { it.endsWith("PreviewRelease", ignoreCase = true) }
require(!performancePreview || (player330Apk && !recoveryApk)) { "Performance preview requires the isolated Player330 identity" }
val performanceStoreFile = envOrLocalProperty("NUVIO_PERF_STORE_FILE")?.let { rootProject.file(it) }
val performanceStorePassword = envOrLocalProperty("NUVIO_PERF_STORE_PASSWORD")
val performanceKeyAlias = envOrLocalProperty("NUVIO_PERF_KEY_ALIAS")
val performanceKeyPassword = envOrLocalProperty("NUVIO_PERF_KEY_PASSWORD")
if (buildsPerformancePreview) require(performancePreview && performanceStoreFile?.isFile == true &&
    performanceStorePassword != null && performanceKeyAlias != null && performanceKeyPassword != null) {
    "Provide a dedicated private performance-preview signing key. Never use the production or temporary debug key."
}
val buildsReleaseApks = requestedTaskNames.any {
    it.startsWith("assemble", ignoreCase = true) && it.endsWith("Release", ignoreCase = true) && !it.endsWith("PreviewRelease", ignoreCase = true)
}

if (buildsReleaseApks) require(releaseKeystore != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
    "Release signing identity is required. Restore the existing keystore; debug signing is not a release fallback."
}

android {
    namespace = "com.nuvio.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.android.compileSdkMinor.get().toInt()
    // Build-only CI may use an already installed compatible NDK when the AGP
    // default archive is unavailable. Regular builds retain the AGP default.
    providers.gradleProperty("nuvio.ndk.version").orNull?.let { ndkVersion = it }

    signingConfigs {
        if (performancePreview) create("performancePreview") {
            storeFile = performanceStoreFile
            storePassword = performanceStorePassword
            keyAlias = performanceKeyAlias
            keyPassword = performanceKeyPassword
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        create("release") {
            if (releaseKeystore != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
                storeFile = releaseKeystore
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    defaultConfig {
        applicationId = when {
            player330Apk -> "com.nuvio.enhanced.player330"
            recoveryApk -> "com.nuvio.enhanced.recovery"
            else -> "com.nuvio.enhanced"
        }
        manifestPlaceholders["appDisplayName"] = when {
            player330Apk -> "Nuvio Player 330"
            recoveryApk -> "Nuvio Enhanced Recovery"
            else -> "Nuvio Enhanced"
        }
        manifestPlaceholders["localPlayerAffinity"] = when {
            player330Apk -> "com.nuvio.enhanced.player330.localplayer"
            recoveryApk -> "com.nuvio.enhanced.recovery.localplayer"
            else -> "com.nuvio.app.localplayer"
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = releaseAppVersionCode
        versionName = releaseAppVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            proguardFiles("../composeApp/proguard-cloudstream-full.pro")
        }
        create("playstore") {
            dimension = "distribution"
        }
    }

    sourceSets.getByName("full") {
        manifest.srcFile("src/full/AndroidManifest.xml")
        jniLibs.directories.add("../composeApp/src/full/jniLibs")
    }

    sourceSets.getByName("androidTest").assets.srcDir("../testFixtures")

    if (providers.gradleProperty("nuvio.localPlaybackMatrix").orNull == "true") {
        sourceSets.getByName("androidTest") {
            kotlin.setSrcDirs(listOf("src/localPlaybackAndroidTest/kotlin"))
            assets.srcDir("../.cache/local-playback-fixtures")
        }
    }

    if (providers.gradleProperty("nuvio.playerSmokeTest").orNull == "true") {
        sourceSets.getByName("androidTest") {
            java.setSrcDirs(listOf("src/v123AndroidTest/kotlin"))
        }
    }

    sourceSets.getByName("main") {
        jniLibs.directories.add("build/generated/usenet/jniLibs")
        assets.directories.add("../native/usenet/licenses")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libnuvio_usenet.so"
            excludes += listOf("lib/*/libsherpa-onnx-c-api.so", "lib/*/libsherpa-onnx-cxx-api.so")
            pickFirsts += listOf(
                "lib/*/libc++_shared.so",
                "lib/*/libavcodec.so",
                "lib/*/libavutil.so",
                "lib/*/libswscale.so",
                "lib/*/libswresample.so"
            )
        }
    }

    androidResources {
        noCompress += "cvr"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    splits {
        abi {
            isEnable = buildsReleaseApks
            reset()
            // TV builds pass -Pnuvio.apk.abis=arm64-v8a,armeabi-v7a;
            // default (phone workflow, no property) stays arm64-v8a only.
            val apkAbis = providers.gradleProperty("nuvio.apk.abis").orNull
                ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?: listOf("arm64-v8a")
            apkAbis.forEach { include(it) }
            isUniversalApk = false
        }
    }

    buildTypes {
        if (providers.gradleProperty("nuvio.preview170").orNull == "true") {
            sourceSets.getByName("debug").manifest.srcFile("src/preview170/AndroidManifest.xml")
            getByName("debug") {
                applicationIdSuffix = ".preview170"
                // The preview is a standalone ARM64 phone APK. Rust's ABI setting
                // alone does not filter transitive AAR or generated native libraries.
                ndk {
                    abiFilters.clear()
                    abiFilters.add("arm64-v8a")
                }
                manifestPlaceholders["appDisplayName"] = "Nuvio 1.70 Test"
                manifestPlaceholders["localPlayerAffinity"] = "com.nuvio.enhanced.player330.preview170.localplayer"
            }
        }
        getByName("release") {
            val minifyRelease = providers.gradleProperty("releaseMinifyEnabled")
                .map(String::toBooleanStrict)
                .getOrElse(true)
            isMinifyEnabled = minifyRelease
            isShrinkResources = minifyRelease
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "../composeApp/proguard-rules.pro",
            )
            if (releaseKeystore != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("debug")
            }
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    // Non-debug isolated performance candidate. Keep release-class execution,
    // but don't introduce R8 changes to reflected CloudStream/plugin host APIs.
    // The dedicated signer and package ID protect existing Player330 and debug installs.
    if (performancePreview) {
        buildTypes.create("previewRelease") {
            initWith(buildTypes.getByName("release"))
            matchingFallbacks += "release"
            // An unconfigured preview signer must never be used to update the installed app.
            val sideBySide = downloadTestInstall
            val suffix = when {
                providers.gradleProperty("nuvio.batchView372").orNull == "true" -> ".preview170perf.batchview372"
                sideBySide -> ".preview170perf.downloads372"
                else -> ".preview170perf"
            }
            applicationIdSuffix = suffix
            manifestPlaceholders["appDisplayName"] = if (sideBySide) "Nuvio Downloads 372" else "Nuvio 1.70 Performance"
            manifestPlaceholders["localPlayerAffinity"] = "com.nuvio.enhanced.player330" + suffix + ".localplayer"
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("performancePreview")
            ndk {
                abiFilters.clear()
                abiFilters.add("arm64-v8a")
            }
        }
    }

    // Headless CI-only release/D8 reproduction. Never used for a distributable APK:
    // isolated application ID + disposable CI debug signer, no access to Player330 data/key.
    if (providers.gradleProperty("nuvio.playbackReleaseRegression").orNull == "true") {
        buildTypes.create("playbackRegression") {
            initWith(buildTypes.getByName("release"))
            applicationIdSuffix = ".playbackregression"
            isDebuggable = false
            isMinifyEnabled = false // Match delivered Player330 release assembly.
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        // On API36 the platform provides java.time. L8 otherwise puts a second,
        // independently trimmed j$.time into the instrumentation APK, shadowing
        // target-app methods (ZoneId.of/LocalDate.now). This is test-only: the
        // shipped release still uses its original core-library desugaring config.
        defaultConfig.minSdk = 36
        testBuildType = "playbackRegression"
        sourceSets.getByName("playbackRegression") {
            kotlin.srcDir("src/debug/kotlin")
            manifest.srcFile("src/debug/AndroidManifest.xml")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = providers.gradleProperty("nuvio.playbackReleaseRegression").orNull != "true"
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

@CacheableTask
abstract class CargoNdkBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal
    abstract val workspace: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val crate: Property<String>

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:OutputDirectory
    abstract val jniLibs: DirectoryProperty

    @TaskAction
    fun build() {
        val out = jniLibs.get().asFile.apply {
            deleteRecursively()
            mkdirs()
        }
        exec.exec {
            workingDir = workspace.get().asFile
            environment("ANDROID_NDK_HOME", ndk.get().asFile.path)
            commandLine(
                listOf(cargo(), "ndk", "--platform", minSdk.get().toString()) +
                    abis.get().flatMap { listOf("-t", it) } +
                    listOf("-o", out.path, "build", "--release", "-p", crate.get()),
            )
        }
    }

    private fun cargo(): String {
        val home = System.getenv("CARGO_HOME")?.let(::File) ?: File(System.getProperty("user.home"), ".cargo")
        val name = if (System.getProperty("os.name").startsWith("Windows")) "cargo.exe" else "cargo"
        return File(home, "bin/$name").takeIf { it.exists() }?.path ?: "cargo"
    }
}

val native = rootProject.layout.projectDirectory.dir("native")
val rust = tasks.register<CargoNdkBuild>("buildRust") {
    workspace = native
    sources.from(fileTree(native) { exclude("target/**", "**/*.md") })
    crate = "aiostreams-native-android"
    abis = providers.gradleProperty("nuvio.apk.abis").orNull
        ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
        ?.also { requested -> require(requested.all { it in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }) }
        ?: listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    minSdk = libs.versions.android.minSdk.get().toInt()
    ndkVersion = androidComponents.sdkComponents.ndkDirectory.map { it.asFile.name }
    ndk = androidComponents.sdkComponents.ndkDirectory
    jniLibs = layout.buildDirectory.dir("cargo/jniLibs")
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        if (providers.gradleProperty("nuvio.preview170").orNull != "true") {
            variant.applicationId.set("com.nuviodebug.com")
        }
    }
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(rust, CargoNdkBuild::jniLibs)
    }
}

sentry {
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(sentryMappingUploadEnabled)
    uploadNativeSymbols.set(false)
    autoUploadNativeSymbols.set(false)
    includeNativeSources.set(false)
    includeSourceContext.set(false)
    autoUploadSourceContext.set(false)
    includeDependenciesReport.set(false)
    telemetry.set(false)
    sentryAuthToken?.let(authToken::set)
    sentryOrg?.let(org::set)
    sentryProject?.let(projectName::set)
    ignoredBuildTypes.set(setOf("debug", "previewRelease"))
    autoInstallation {
        enabled.set(false)
    }
    tracingInstrumentation {
        enabled.set(false)
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.appcompat)
    implementation("com.google.android.material:material:1.12.0")
    implementation(libs.compose.runtime)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    debugImplementation(libs.compose.uiTooling)
    debugImplementation(libs.androidx.activity.compose)
    debugImplementation(libs.kyant.backdrop)
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation(libs.androidx.testExt.junit)
    androidTestImplementation(libs.androidx.activity.compose)
    androidTestImplementation(libs.compose.foundation)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:${libs.versions.composeMultiplatform.get()}")
    debugImplementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
    if (providers.gradleProperty("nuvio.playbackReleaseRegression").orNull == "true") {
        add("playbackRegressionImplementation", libs.androidx.activity.compose)
        add("playbackRegressionImplementation", libs.kyant.backdrop)
        add("playbackRegressionImplementation", "androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
    }
}

extra["usenetSdkDirectory"] = androidComponents.sdkComponents.sdkDirectory.get().asFile.absolutePath
extra["usenetNdkVersion"] = android.ndkVersion
apply(from = rootProject.file("native/usenet/android.gradle.kts"))
