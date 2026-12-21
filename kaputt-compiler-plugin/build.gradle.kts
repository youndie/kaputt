plugins {
    id("org.jetbrains.kotlin.jvm")
    `maven-publish`
}

kotlin {
    jvmToolchain(21)
}

val kotlinVersion = libs.versions.kotlin.get()

// Jars handed to the in-process compiler invoked by the tests: the fixture
// snippets compile against the stdlib and the mutation runtime.
val fixtureCompileClasspath: Configuration by configurations.creating {
    isCanBeConsumed = false
}

// The serialization compiler plugin, for the fixtures that check code another plugin generates
// (#8): it runs before this one, as it does in a consumer's build.
val fixtureSerializationPlugin: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:$kotlinVersion")

    testImplementation(kotlin("test"))
    testImplementation(project(":kaputt-runtime"))
    testImplementation("org.jetbrains.kotlin:kotlin-compiler-embeddable:$kotlinVersion")

    fixtureCompileClasspath(project(":kaputt-runtime"))
    fixtureCompileClasspath("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")
    fixtureCompileClasspath("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.11.0")
    fixtureSerializationPlugin("org.jetbrains.kotlin:kotlin-serialization-compiler-plugin-embeddable:$kotlinVersion")
}

tasks.test {
    dependsOn(tasks.jar)
    inputs.files(fixtureCompileClasspath)
    inputs.files(fixtureSerializationPlugin)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-Dmutation.test.pluginJar=${tasks.jar.get().archiveFile.get().asFile.absolutePath}",
                "-Dmutation.test.fixtureClasspath=${fixtureCompileClasspath.asPath}",
                "-Dmutation.test.serializationPlugin=${fixtureSerializationPlugin.singleFile.absolutePath}",
            )
        },
    )
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}
