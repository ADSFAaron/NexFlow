import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val physicalUiTest = providers.gradleProperty("physicalUiTest").isPresent

// Release signing — values live in app/keystore.properties (git-ignored).
// Absent on machines without the upload key (e.g. CI for debug builds); the
// release signingConfig simply stays unconfigured in that case.
val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        load(keystorePropertiesFile.inputStream())
    }
}

android {
    namespace = "com.nexflow"
    // 37.2 (a minor SDK release of Android 17), not 37: Compose BOM 2026.12 and newer
    // require compileSdk 37.1+. targetSdk stays 37 — compileSdk only decides which APIs
    // can be called, targetSdk decides which runtime behaviour the app opts into.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.adsf.nexflow"
        minSdk = 30
        targetSdk = 37
        versionCode = 17
        versionName = "1.10.0"

        testInstrumentationRunner = "com.nexflow.HiltTestRunner"
        manifestPlaceholders["nexflowAppLabel"] = "@string/app_name"
    }

    flavorDimensions += "distribution"
    productFlavors {
        // Full build for GitHub Releases / sideload — keeps SMS & phone-call features.
        create("github") {
            dimension = "distribution"
        }
        // Google Play build — SMS/Call permissions and code are excluded (Play restricts
        // SMS/Call permissions to default handler apps). See src/github vs src/play.
        create("play") {
            dimension = "distribution"
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (physicalUiTest) {
                applicationIdSuffix = ".uitest"
                manifestPlaceholders["nexflowAppLabel"] = "NexFlow UI Test"
            }
        }
        release {
            isMinifyEnabled = true
            // Drops resources nothing references once R8 has removed the code that used them.
            // Safe because nothing looks resources up by name (no getIdentifier); if that ever
            // changes, list those in res/raw/keep.xml with tools:keep.
            isShrinkResources = true
            // Bundle native debug symbols (from dependency .so files, e.g. androidx.graphics.path)
            // so Play can symbolicate native crash/ANR stack traces. Clears the Play Console
            // "no debug symbols" warning.
            ndk {
                debugSymbolLevel = "FULL"
            }
            // Only attach the signing config when the keystore is present, so
            // release builds on machines without it still configure (just unsigned).
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // The release build under a name of its own, so :smoke can start what R8 produced on a
        // device that also has the real app. Only these three things may differ from release: any
        // other difference and the smoke test stops being about the APK users get.
        create("releaseSmoke") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".smoke"
            manifestPlaceholders["nexflowAppLabel"] = "NexFlow Smoke"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        // BuildConfig.DEBUG gates verbose Gemini request/response logging in GeminiClient.
        buildConfig = true
    }
    testOptions {
        // android.util.Log used in GeminiClient/AiChatOrchestrator becomes a no-op in JVM
        // unit tests instead of throwing "not mocked".
        unitTests.isReturnDefaultValues = true

        // Robolectric needs the merged resources/manifest to inflate real strings and themes.
        unitTests.isIncludeAndroidResources = true

        // Compose Preview screenshot tests — see app/src/screenshotTest. Needs both flags in
        // gradle.properties. Only github: nothing previewed is flavor-specific, so a second set
        // of reference images would only be a second thing to update.
        screenshotTests.create("screenshotTest") {
            engineVersion = libs.versions.screenshot.get()
            targetVariants.add("githubDebug")

            dependencies {
                implementation(libs.androidx.compose.ui.tooling)
                implementation(libs.screenshot.validation.api)
            }
        }

        // Emulators CI can boot on its own, so connected tests stop depending on someone
        // having a phone plugged in. ATD ("automated test device") images ship without the
        // launcher and most system apps — they boot far faster and are the image type Google
        // recommends for headless instrumentation runs.
        managedDevices {
            localDevices {
                // Newest ATD image available; there is no aosp-atd for API 37 yet, so this is
                // as close to compileSdk as a managed device gets. The only API-level-sensitive
                // device test (TimeTriggerEndToEndTest: exact alarms denied by default, foreground
                // service types) needs this one; the rest behave the same on any level.
                create("api36") {
                    device = "Pixel 6"
                    apiLevel = 36
                    systemImageSource = "aosp-atd"
                }
            }
        }
    }

    lint {
        // Lint runs as a CI gate, so a regression has to break the build instead of scrolling
        // past in the log. There is no baseline: the project is at zero findings, warnings
        // included, and stays there. A finding that is deliberate gets @SuppressLint /
        // tools:ignore at that one spot with a comment saying why, never a project-wide switch.
        abortOnError = true
        warningsAsErrors = true
        // These three query the network for newer artifact versions, so their findings change
        // whenever an upstream release happens rather than when this repo does. Baselining
        // them would mean a baseline that rots on its own; leaving them on would mean lint
        // needs network in CI. Dependency freshness is a deliberate decision here anyway —
        // see the KSP/Kotlin version note in libs.versions.toml.
        disable += setOf("NewerVersionAvailable", "GradleDependency", "AndroidGradlePluginVersion")
    }
}

androidComponents {
    // The smoke test only covers the APK the release workflow publishes, which is github's.
    beforeVariants(selector().withBuildType("releaseSmoke").withFlavor("distribution" to "play")) {
        it.enable = false
    }
}

android.sourceSets.getByName("androidTest").assets.directories.add("../core/flow-schema/src/test/resources")

room {
    schemaDirectory("$projectDir/schemas")
}

tasks.withType<Test> {
    useJUnitPlatform()

    // FlowCatalogTest compares the editors against docs/flow-catalog.json, or rewrites it when
    // run with -PupdateCatalog. Declared as an input so editing the file reruns the check.
    val catalog = rootProject.file("docs/flow-catalog.json")
    inputs.files(catalog).withPropertyName("flowCatalog")
    systemProperty("nexflow.catalogFile", catalog.absolutePath)
    systemProperty("nexflow.updateCatalog", providers.gradleProperty("updateCatalog").isPresent)
}

// See the Hilt note in dependencies{}: keeps Hilt's annotation processing able to read the
// metadata of Kotlin classes compiled by the Kotlin version this project uses.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "kotlin-metadata-jvm") {
            useVersion(libs.versions.kotlin.get())
        }
    }
}

dependencies {
    // Core modules
    implementation(project(":core:automation"))
    implementation(project(":core:flow-schema"))
    // The store's own validator, so the submission wizard checks with the rules the store's CI runs.
    implementation(project(":core:flow-store-tools"))
    implementation(project(":core:macrodroid-compat"))

    // Bundled OCR models for the GitHub accessibility runtime.
    add("githubImplementation", "com.google.mlkit:text-recognition:16.0.1")
    add("githubImplementation", "com.google.mlkit:text-recognition-chinese:16.0.1")

    // The Play build asks Google Play whether a newer version is published (and is only ever
    // updated from there). The GitHub build must not carry this library.
    add("playImplementation", "com.google.android.play:app-update:2.1.0")

    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    // AppCompat — provides AppCompatDelegate.setApplicationLocales for in-app
    // language switching with backport to API 30–32 (per-app language prefs).
    implementation(libs.androidx.appcompat)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Hilt
    // Hilt 2.61 is built against Kotlin 2.4 and carries kotlin-metadata-jvm 2.4.0, which refuses
    // to read the metadata Kotlin 2.5 writes ("Provided Metadata instance has version 2.5.0, while
    // maximum supported version is 2.4.0") — hiltJavaCompile then fails. That library is the
    // thing the error says to update, so it is pinned to the project's Kotlin version in
    // configurations{} below. Drop that block once Hilt ships against Kotlin 2.5.
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // Ktor (GitHub API)
    implementation(libs.ktor.client.android)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    // Flow Store: verifies the store index's Ed25519 signature
    implementation(libs.tink.android)

    // WorkManager + Hilt integration
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.compiler.work)

    // Glance Widget (Phase 2)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // Drag-to-reorder
    implementation(libs.reorderable)

    // Google Location Services (Geofencing)
    implementation(libs.play.services.location)

    // Image cropper (wallpaper action — aspect-locked crop UI)
    implementation(libs.android.image.cropper)

    // Coil (contributor avatar images on the About screen)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)

    // Test
    testImplementation(libs.junit)
    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit5.platform.launcher)
    testRuntimeOnly(libs.junit5.vintage.engine)
    testImplementation(libs.mockk)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    // HostileConfigTest asks the real graph for every ActionExecutor, so a new one is covered
    // without being listed anywhere.
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.android.compiler)
    // Robolectric layer: Compose UI and navigation tests that need an Android runtime but no
    // device. See app/src/test/resources/robolectric.properties for the SDK level they run at.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.navigation.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    // MigrationTestHelper. The Room Gradle plugin's schemaDirectory feeds app/schemas into
    // androidTest assets, which is where the helper looks for the exported schema JSON.
    androidTestImplementation(libs.room.testing)
    kspAndroidTest(libs.hilt.android.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
