package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.SecretFinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java line-by-line detector for accidental secrets, tokens, keys, and credentials
 * in text resources. Findings never expose raw secret values.
 */
public final class SecretContentScanner {
    private static final Pattern PEM_PRIVATE_KEY =
        Pattern.compile("-----BEGIN ([A-Z0-9 ]+ )?PRIVATE KEY-----");
    private static final Pattern IGNITION_API_TOKEN =
        Pattern.compile("\\big_[A-Za-z0-9_-]{16,}\\b");
    private static final Pattern GITHUB_TOKEN =
        Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{22,})\\b");
    private static final Pattern GITLAB_TOKEN =
        Pattern.compile("\\bglpat-[A-Za-z0-9_-]{20,}\\b");
    private static final Pattern AWS_ACCESS_KEY =
        Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b");
    private static final Pattern SLACK_TOKEN =
        Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b");
    private static final Pattern AI_API_KEY =
        Pattern.compile("\\bsk-(proj-|ant-)?[A-Za-z0-9_-]{20,}\\b");
    private static final Pattern JWT_TOKEN =
        Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b");
    private static final Pattern URL_CREDENTIALS =
        Pattern.compile("(https?)://[^/\\s:@]+:[^/\\s@]+@[^\\s]+");
    private static final Pattern HARDCODED_SECRET = Pattern.compile(
        "(?i)(?:[\"'])?\\b(password|passwd|pwd|secret|api_key|apikey|access_token|auth_token|client_secret|private_key)\\b"
            + "(?:[\"'])?\\s*[:=]\\s*([\"'])([^\"'\\r\\n]{8,})\\2"
    );

    private static final List<TokenRule> TOKEN_RULES = List.of(
        new TokenRule("IGNITION_API_TOKEN", IGNITION_API_TOKEN),
        new TokenRule("GITHUB_TOKEN", GITHUB_TOKEN),
        new TokenRule("GITLAB_TOKEN", GITLAB_TOKEN),
        new TokenRule("AWS_ACCESS_KEY", AWS_ACCESS_KEY),
        new TokenRule("SLACK_TOKEN", SLACK_TOKEN),
        new TokenRule("AI_API_KEY", AI_API_KEY),
        new TokenRule("JWT_TOKEN", JWT_TOKEN)
    );

    private SecretContentScanner() {
    }

    public static List<SecretFinding> scan(String path, String content) {
        if (content == null || content.isEmpty()) {
            return List.of();
        }
        String normalizedPath = IgnitionResourceClassifier.normalize(path);
        String[] lines = content.split("\\r\\n|\\n|\\r", -1);
        List<SecretFinding> findings = new ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i];

            if (PEM_PRIVATE_KEY.matcher(line).find()) {
                findings.add(new SecretFinding(
                    normalizedPath, "PEM_PRIVATE_KEY", lineNo, "-----BEGIN *** PRIVATE KEY-----"
                ));
            }

            for (TokenRule rule : TOKEN_RULES) {
                Matcher m = rule.pattern().matcher(line);
                while (m.find()) {
                    findings.add(new SecretFinding(
                        normalizedPath, rule.name(), lineNo, redactPrefix(m.group())
                    ));
                }
            }

            Matcher urlMatcher = URL_CREDENTIALS.matcher(line);
            while (urlMatcher.find()) {
                String scheme = urlMatcher.group(1);
                findings.add(new SecretFinding(
                    normalizedPath, "URL_CREDENTIALS", lineNo, scheme + "://***"
                ));
            }

            Matcher secretMatcher = HARDCODED_SECRET.matcher(line);
            while (secretMatcher.find()) {
                String key = secretMatcher.group(1);
                String value = secretMatcher.group(3);
                if (!isPlaceholder(value)) {
                    findings.add(new SecretFinding(
                        normalizedPath, "HARDCODED_SECRET", lineNo, key + "=***"
                    ));
                }
            }
        }

        return List.copyOf(findings);
    }

    public static boolean hasSecrets(String path, String content) {
        return !scan(path, content).isEmpty();
    }

    private static String redactPrefix(String match) {
        if (match == null || match.length() < 4) {
            return "***";
        }
        return match.substring(0, 4) + "***";
    }

    private static boolean isPlaceholder(String rawValue) {
        String v = rawValue.trim();
        String lower = v.toLowerCase(Locale.ROOT);
        if (v.startsWith("${") && v.endsWith("}")) {
            return true;
        }
        if (v.startsWith("{{") && v.endsWith("}}")) {
            return true;
        }
        if (v.startsWith("<") && v.endsWith(">")) {
            return true;
        }
        return lower.contains("redacted")
            || lower.contains("changeme")
            || lower.contains("change-me")
            || lower.contains("example")
            || lower.contains("placeholder")
            || lower.contains("your-")
            || v.contains("***")
            || lower.startsWith("env.");
    }

    private record TokenRule(String name, Pattern pattern) {}
}
