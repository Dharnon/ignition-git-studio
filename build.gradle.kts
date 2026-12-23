plugins {
    alias(libs.plugins.modl)
}

allprojects {
    group = "io.rungsmith.ignition.gitstudio"
    version = "0.4.1"
}

subprojects {
    repositories {
        mavenCentral()
        maven {
            name = "inductiveautomation-releases"
            url = uri("https://nexus.inductiveautomation.com/repository/inductiveautomation-releases/")
        }
        maven {
            name = "inductiveautomation-public"
            url = uri("https://nexus.inductiveautomation.com/repository/public/")
        }
    }
}

val shouldSignModl = providers.gradleProperty("signModl").map { it.equals("true", ignoreCase = true) }.getOrElse(false)

ignitionModule {
    name.set("Ignition Git Studio")
    fileName.set("IgnitionGitStudio")
    id.set("io.rungsmith.ignition.gitstudio")
    moduleVersion.set("${project.version}")
    moduleDescription.set(
        "VS Code-grade Git workbench for Ignition 8.3 with interactive multi-branch Commit Graph, " +
            "first-class Git Worktrees, Ignition-aware staging & diffs, and live Gateway rescan safety " +
            "in both the Gateway React WebUI and Designer."
    )
    requiredIgnitionVersion.set("8.3.0")
    freeModule.set(true)

    projectScopes.putAll(
        mapOf(
            ":common" to "GD",
            ":gateway" to "G",
            ":designer" to "D",
            ":web-ui" to "G",
        )
    )

    hooks.putAll(
        mapOf(
            "io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook" to "G",
            "io.rungsmith.ignition.gitstudio.designer.GitStudioDesignerHook" to "D",
        )
    )

    skipModlSigning.set(!shouldSignModl)
}

if (shouldSignModl) {
    tasks.named("signModule") {
        // Configured via Gradle properties: ignition.signing.keystoreFile, keystorePassword,
        // certFile, certAlias, certPassword
    }
}

// io.ia.sdk.modl attaches zipModule / signModule / buildReport tasks to the lifecycle.
