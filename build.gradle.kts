plugins {
    id("com.diffplug.spotless") version "8.10.0" apply false
}

import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

// A snapshot build passes its whole version (`-PVERSION=0.1.0.42`); without it the
// version is the head in gradle.properties.
providers.gradleProperty("VERSION").orNull?.let { built ->
    allprojects { version = built }
}

subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension>("publishing") {
            // The snapshot repository the fork's snapshots go to, written with the
            // credentials publish-wip passes as ORG_GRADLE_PROJECT_REPOSILITE_*.
            repositories {
                maven {
                    name = "wip"
                    url = uri("https://reposilite.kotlin.website/snapshots")
                    credentials {
                        username = providers.gradleProperty("REPOSILITE_USER").orNull
                        password = providers.gradleProperty("REPOSILITE_SECRET").orNull
                    }
                }
            }
            publications.withType(MavenPublication::class.java).configureEach {
                pom {
                    name.set("kaputt: ${project.name}")
                    description.set(
                        "Kotlin-Multiplatform-first mutation testing: an IR compiler plugin " +
                            "generating mutant schemata plus a Gradle plugin running the " +
                            "kotlin-test suites once per mutant.",
                    )
                    licenses {
                        license {
                            name.set("The Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    developers {
                        developer {
                            id.set("JohannesPtaszyk")
                            name.set("Johannes Ptaszyk")
                        }
                    }
                    url.set("https://github.com/JohannesPtaszyk/kaputt")
                    scm {
                        url.set("https://github.com/JohannesPtaszyk/kaputt")
                    }
                }
            }
        }
    }
}

subprojects {
    apply(plugin = "com.diffplug.spotless")
    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension>("spotless") {
        kotlin {
            target("src/**/*.kt")
            ktlint()
        }
        kotlinGradle {
            target("*.gradle.kts")
            ktlint()
        }
    }
}
