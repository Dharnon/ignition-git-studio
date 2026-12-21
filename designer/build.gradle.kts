plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion.set(libs.versions.java.map(JavaLanguageVersion::of))
    }
}

dependencies {
    compileOnly(libs.ignition.common)
    compileOnly(libs.ignition.designer)
    compileOnly(projects.common)

    modlImplementation(libs.java.diff.utils)

    testImplementation(libs.ignition.common)
    testImplementation(libs.ignition.designer)
    testImplementation(projects.common)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}
