plugins {
    kotlin("jvm") version "2.5.0"
    id("dev.pott.kaputt")
}

dependencies {
    testImplementation(kotlin("test-junit"))
}

kotlin {
    jvmToolchain(21)
}

mutation {
    operators.addAll("negate-conditional", "string-literal")
}
