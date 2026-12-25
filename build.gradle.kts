import io.ia.sdk.gradle.modl.task.SignModule

plugins {
    alias(libs.plugins.modl)
}

allprojects {
    group = "io.rungsmith.ignition.gitstudio"
    version = "0.5.1"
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
    tasks.named<SignModule>("signModule") {
        fun propOrEnv(propName: String, envName: String): String? =
            providers.gradleProperty(propName).orNull?.takeIf { it.isNotBlank() }
                ?: providers.environmentVariable(envName).orNull?.takeIf { it.isNotBlank() }

        propOrEnv("ignition.signing.keystoreFile", "IGNITION_SIGNING_KEYSTORE_FILE")?.let {
            keystorePath.set(it)
        }
        propOrEnv("ignition.signing.keystorePassword", "IGNITION_SIGNING_KEYSTORE_PASSWORD")?.let {
            keystorePw.set(it)
        }
        propOrEnv("ignition.signing.certFile", "IGNITION_SIGNING_CERT_FILE")?.let {
            certFilePath.set(it)
        }
        propOrEnv("ignition.signing.certAlias", "IGNITION_SIGNING_CERT_ALIAS")?.let {
            alias.set(it)
        }
        propOrEnv("ignition.signing.certPassword", "IGNITION_SIGNING_CERT_PASSWORD")?.let {
            certPw.set(it)
        }
    }
}

// io.ia.sdk.modl attaches zipModule / signModule / buildReport tasks to the lifecycle.
