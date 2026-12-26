plugins {
    alias(libs.plugins.android.test)
}

/**
 * The app's own strings, compiled into this APK: the test then finds text in whatever language the
 * phone is set to, and a renamed or deleted string breaks the build instead of the run.
 */
abstract class CopyAppStrings : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val strings: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val root = output.get().asFile
        root.deleteRecursively()
        // <values-xx>/strings.xml
        strings.files.forEach { it.copyTo(root.resolve(it.parentFile.name).resolve(it.name)) }
    }
}

// Starts the shrunk release build and uses it from outside, the way a person would. It runs in a
// process of its own (self-instrumenting), so unlike app/src/androidTest it neither replaces the
// Application class nor needs to share the app's signature: the same test APK can check the signed
// release. Run it with tools/run-smoke.sh.
android {
    namespace = "com.nexflow.smoke"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 30
        targetSdk = 37
        testApplicationId = "com.adsf.nexflow.smoke.test"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    flavorDimensions += "distribution"
    productFlavors {
        create("github") { dimension = "distribution" }
    }
    buildTypes {
        create("releaseSmoke") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

val copyAppStrings = tasks.register<CopyAppStrings>("copyAppStrings") {
    strings.from(fileTree("../app/src/main/res") { include("values*/strings.xml") })
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "releaseSmoke" }
    onVariants { it.sources.res?.addGeneratedSourceDirectory(copyAppStrings, CopyAppStrings::output) }
}

dependencies {
    implementation(libs.androidx.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.uiautomator)
}
