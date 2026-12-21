plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion.set(libs.versions.java.map(JavaLanguageVersion::of))
    }
}

val isWindows = System.getProperty("os.name").lowercase().contains("windows")
val npmCmd = if (isWindows) "npm.cmd" else "npm"
val generatedResourcesDir = layout.buildDirectory.dir("generated-resources")

val npmInstall by tasks.registering(Exec::class) {
    group = "node"
    description = "Install web-ui npm dependencies"
    workingDir = projectDir
    commandLine(npmCmd, "install", "--no-audit", "--no-fund")
    inputs.file(file("package.json"))
    if (file("package-lock.json").exists()) {
        inputs.file(file("package-lock.json"))
    }
    outputs.dir(file("node_modules"))
}

val npmBuild by tasks.registering(Exec::class) {
    group = "build"
    description = "Build Ignition 8.3 SystemJS UMD bundle for Gateway WebUI"
    dependsOn(npmInstall)
    workingDir = projectDir
    commandLine(npmCmd, "run", "build")
    inputs.file(file("package.json"))
    inputs.file(file("tsconfig.json"))
    inputs.file(file("webpack.config.js"))
    inputs.dir(file("src"))
    outputs.file(generatedResourcesDir.map { it.file("mounted/gitStudio.js") })
}

sourceSets {
    main {
        output.dir(
            mapOf("builtBy" to listOf(npmBuild)),
            generatedResourcesDir
        )
    }
}

tasks.named("processResources") {
    dependsOn(npmBuild)
}
