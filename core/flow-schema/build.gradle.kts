plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    jvmToolchain(11)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit5.api)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit5.platform.launcher)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.processResources {
    from(rootProject.file("docs/flow-catalog.json")) {
        into("com/nexflow/core/flowschema")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // GuideExamplesTest checks the agent guide and its example files: an edit there must rerun it.
    inputs.dir(rootProject.file("docs/ui-automation")).withPathSensitivity(PathSensitivity.RELATIVE)
}
