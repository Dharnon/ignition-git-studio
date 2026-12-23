package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.SecretFinding;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretContentScannerTest {

    @Test
    void detectsAllConfiguredSecretRulesWithoutLeakingRawValues() {
        String pemSecret = "-----BEGIN RSA PRIVATE KEY-----";
        String ignitionToken = "ig_0123456789abcdefXYZ";
        String githubToken = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1";
        String gitlabToken = "glpat-" + "1234567890abcdefghij";
        String awsKey = "AKIA" + "IOSFODNN7EXAMPLE";
        String slackToken = "xoxb-" + "1234567890-abcdef";
        String aiKey = "sk-proj-" + "1234567890abcdefghij1234";
        String jwtToken = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U";
        String urlCreds = "https://admin:SuperSecretPass99@git.internal.local/repo.git";
        String hardcodedSecret = "S3cr3tValue!2026";

        String content = String.join("\n",
            pemSecret,
            "token = \"" + ignitionToken + "\"",
            "GH = \"" + githubToken + "\"",
            "GL = \"" + gitlabToken + "\"",
            "AWS = \"" + awsKey + "\"",
            "SLACK = \"" + slackToken + "\"",
            "AI = \"" + aiKey + "\"",
            "JWT = \"" + jwtToken + "\"",
            "remote = \"" + urlCreds + "\"",
            "password = \"" + hardcodedSecret + "\""
        );

        Map<String, String> ruleToRaw = Map.of(
            "PEM_PRIVATE_KEY", pemSecret,
            "IGNITION_API_TOKEN", ignitionToken,
            "GITHUB_TOKEN", githubToken,
            "GITLAB_TOKEN", gitlabToken,
            "AWS_ACCESS_KEY", awsKey,
            "SLACK_TOKEN", slackToken,
            "AI_API_KEY", aiKey,
            "JWT_TOKEN", jwtToken,
            "URL_CREDENTIALS", "SuperSecretPass99",
            "HARDCODED_SECRET", hardcodedSecret
        );

        assertTrue(SecretContentScanner.hasSecrets("ignition/script-python/auth/code.py", content));
        List<SecretFinding> findings = SecretContentScanner.scan("ignition/script-python/auth/code.py", content);

        for (Map.Entry<String, String> expected : ruleToRaw.entrySet()) {
            assertTrue(
                findings.stream().anyMatch(f -> f.rule().equals(expected.getKey())),
                "Expected rule " + expected.getKey() + " to fire"
            );
            for (SecretFinding finding : findings) {
                assertFalse(
                    finding.redactedMatch().contains(expected.getValue()),
                    "Redacted match leaked raw secret for rule " + finding.rule() + ": " + finding.redactedMatch()
                );
            }
        }

        SecretFinding pemFinding = findings.stream()
            .filter(f -> f.rule().equals("PEM_PRIVATE_KEY"))
            .findFirst().orElseThrow();
        assertEquals(1, pemFinding.line());
        assertEquals("-----BEGIN *** PRIVATE KEY-----", pemFinding.redactedMatch());
    }

    @Test
    void ignoresHardcodedSecretPlaceholdersAndShortValues() {
        String safe = """
            password = "${DB_PASSWORD}"
            secret: "{{vault.secret}}"
            api_key = "REDACTED"
            client_secret = "[redacted]"
            passwd = "changeme"
            pwd = "change-me-later"
            apikey = "example-key-123"
            access_token = "placeholder-token"
            auth_token = "your-token-here"
            private_key = "<insert-key-here>"
            password = "********"
            secret = "env.APP_SECRET"
            password = "short"
            """;

        assertFalse(SecretContentScanner.hasSecrets("config.py", safe));
        assertTrue(SecretContentScanner.scan("config.py", safe).isEmpty());
        assertFalse(SecretContentScanner.hasSecrets("empty.py", ""));
        assertFalse(SecretContentScanner.hasSecrets("null.py", null));
    }

    @Test
    void detectsCaseInsensitiveHardcodedSecretKeys() {
        String content = """
            {"CLIENT_SECRET": "TopSecretValue123"}
            api_key: 'AnotherSecret456'
            """;
        List<SecretFinding> findings = SecretContentScanner.scan("cfg.json", content);
        assertEquals(2, findings.size());
        assertEquals(1, findings.get(0).line());
        assertEquals(2, findings.get(1).line());
        assertTrue(findings.stream().noneMatch(f -> f.redactedMatch().contains("TopSecretValue123")));
        assertTrue(findings.stream().noneMatch(f -> f.redactedMatch().contains("AnotherSecret456")));
    }
}
