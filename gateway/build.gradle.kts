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
    compileOnly(libs.ignition.gateway)
    compileOnly(projects.common)

    listOf(libs.jgit.asProvider(), libs.jgit.ssh.apache).forEach { artifact ->
        modlImplementation(artifact) {
            exclude(group = "org.slf4j", module = "slf4j-api")
            exclude(group = "org.slf4j", module = "jcl-over-slf4j")
            exclude(group = "commons-codec", module = "commons-codec")
            exclude(group = "commons-io", module = "commons-io")
            exclude(group = "com.google.code.gson", module = "gson")
            exclude(group = "org.bouncycastle")
            exclude(group = "org.apache.httpcomponents", module = "httpclient")
            exclude(group = "org.apache.httpcomponents", module = "httpcore")
            exclude(group = "org.jetbrains", module = "annotations")
        }
    }
    modlImplementation(libs.java.diff.utils)

    testImplementation(libs.ignition.common)
    testImplementation(libs.ignition.gateway)
    testImplementation(projects.common)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// Exercise SSHD with only the providers shipped by this module and the JDK.
configurations.testRuntimeClasspath {
    exclude(group = "org.bouncycastle")
}
