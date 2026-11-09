// Чистый JVM-модуль без Android: Kotlin JVM, kotlinx.serialization, Kotest (JUnit 5), test fixtures.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    `java-test-fixtures`
}

java {
    sourceCompatibility = CompanionBuild.javaVersion
    targetCompatibility = CompanionBuild.javaVersion
}

kotlin {
    compilerOptions {
        jvmTarget.set(CompanionBuild.jvmTarget)
    }
}

dependencies {
    implementation(libs.lib("kotlinx-serialization-json"))

    testImplementation(libs.lib("kotest-runner"))
    testImplementation(libs.lib("kotest-assertions"))
    testImplementation(libs.lib("kotest-property"))

    // Генераторы Arb и фейки в src/testFixtures используют Kotest Property.
    testFixturesImplementation(libs.lib("kotest-property"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
