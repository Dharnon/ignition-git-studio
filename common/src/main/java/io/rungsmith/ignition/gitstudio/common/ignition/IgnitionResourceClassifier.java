package io.rungsmith.ignition.gitstudio.common.ignition;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.FileChange;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ResourceGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Classifies Ignition 8.3 project & gateway-config paths into logical resources,
 * suppresses metadata-only noise (resource.json / thumbnail.png), and flags sensitive files.
 */
public final class IgnitionResourceClassifier {
    public static final String IGNITION_83_GITIGNORE_TEMPLATE = String.join("\n",
        "# Ignition 8.3 Runtime, Caches & Logs",
        "logs/",
        "*.log",
        "*.bak",
        "*.tmp",
        ".context.tmp",
        "jar-cache/",
        "metricsdb/",
        "temp/",
        "cache/",
        "**/.resources/",
        "",
        "# Databases & Local State",
        "db/",
        "db-backups/",
        "*.idb",
        "*.sqlite",
        "*.s3db",
        "local.db",
        "",
        "# Gateway Instance, Secrets & Certificates (NEVER COMMIT)",
        "ignition.conf",
        "gateway.xml",
        "gateway.xml_clean",
        ".gateway.xml.bak",
        "redundancy.xml",
        ".redundancy.xml.bak",
        "init.properties.bak",
        "commissioning.json",
        "modules.json",
        "*.env",
        "config/secrets/",
        "**/master.key",
        "config/resources/local/",
        "certificates/",
        "keystore/",
        "opcua/",
        "*.cer",
        "*.pem",
        "*.p12",
        "*.jks",
        "",
        "# Ignition Git Studio Linked Worktrees & OS Noise",
        "git-worktrees/",
        ".DS_Store",
        "Thumbs.db",
        ""
    );

    private static final Set<String> METADATA_FILES = Set.of(
        "resource.json",
        "thumbnail.png"
    );

    private IgnitionResourceClassifier() {
    }

    public record ResourceMeta(
        String resourceKey,
        String category,
        String displayName,
        String scope,
        boolean metadataFile,
        boolean sensitive,
        String sensitiveReason
    ) {}

    public static String normalize(String path) {
        if (path == null) {
            return "";
        }
        String p = path.replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }

    public static boolean isMetadataFile(String path) {
        String p = normalize(path);
        int slash = p.lastIndexOf('/');
        String fileName = (slash >= 0 ? p.substring(slash + 1) : p).toLowerCase(Locale.ROOT);
        return METADATA_FILES.contains(fileName);
    }

    public static String detectLanguage(String path) {
        String lower = normalize(path).toLowerCase(Locale.ROOT);
        if (lower.endsWith(".py")) return "python";
        if (lower.endsWith(".json")) return "json";
        if (lower.endsWith(".sql")) return "sql";
        if (lower.endsWith(".xml") || lower.endsWith(".svg") || lower.endsWith(".html")) return "xml";
        if (lower.endsWith(".css") || lower.endsWith(".scss")) return "css";
        return "text";
    }

    public static String sensitiveReason(String path) {
        String p = normalize(path);
        String lower = p.toLowerCase(Locale.ROOT);
        String fileName = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;

        if (lower.startsWith("config/secrets/") || lower.contains("/config/secrets/")) {
            return "Ignition 8.3 encrypted secrets store";
        }
        if (fileName.equals("master.key")) {
            return "Gateway master encryption key";
        }
        if (lower.startsWith("certificates/") || lower.contains("/certificates/")
            || lower.startsWith("keystore/") || lower.contains("/keystore/")) {
            return "TLS/keystore certificate material";
        }
        if (lower.startsWith("opcua/") || lower.contains("/opcua/")) {
            return "OPC UA instance identity/certificates";
        }
        if (lower.startsWith("config/resources/local/") || lower.contains("/config/resources/local/")) {
            return "Node-local Ignition 8.3 configuration";
        }
        if (lower.equals("ignition.conf") || lower.endsWith("/ignition.conf")
            || lower.equals("gateway.xml") || lower.endsWith("/gateway.xml")
            || lower.equals("redundancy.xml") || lower.endsWith("/redundancy.xml")) {
            return "Instance-specific Gateway configuration";
        }
        if (lower.startsWith("db/") || lower.contains("/db/")
            || lower.endsWith(".idb") || lower.endsWith(".sqlite") || lower.endsWith(".s3db")) {
            return "Internal runtime database file";
        }
        if (lower.endsWith(".p12") || lower.endsWith(".jks") || lower.endsWith(".pem")
            || lower.endsWith(".cer") || lower.endsWith(".key") || lower.endsWith(".env")) {
            return "Secret, private key, or certificate file";
        }
        if (lower.startsWith("git-worktrees/") || lower.contains("/git-worktrees/")) {
            return "Linked worktree directory";
        }
        return null;
    }

    public static ResourceMeta classify(String rawPath) {
        String p = normalize(rawPath);
        boolean metadataFile = isMetadataFile(p);
        String sensitiveReason = sensitiveReason(p);
        boolean sensitive = sensitiveReason != null;

        // Pattern 1: Gateway-data repo path "projects/<proj>/..."
        String projectPrefix = null;
        String inner = p;
        if (p.startsWith("projects/")) {
            int nextSlash = p.indexOf('/', "projects/".length());
            if (nextSlash > 0) {
                projectPrefix = p.substring("projects/".length(), nextSlash);
                inner = p.substring(nextSlash + 1);
            }
        }

        // Pattern 2: Gateway 8.3 config resource "config/resources/<layer>/<type>/<name>/..."
        if (p.startsWith("config/resources/")) {
            String rest = p.substring("config/resources/".length());
            String[] parts = rest.split("/");
            String layer = parts.length > 0 ? parts[0] : "core";
            String scope = switch (layer) {
                case "core" -> "CONFIG_CORE";
                case "local" -> "CONFIG_LOCAL";
                default -> "CONFIG_MODE";
            };
            String typeSeg = parts.length > 1 ? parts[1] : "config";
            String resourceDir = parts.length >= 3
                ? "config/resources/" + layer + "/" + typeSeg + "/" + parts[2]
                : parentDir(p);
            String label = parts.length >= 3 ? typeSeg + "/" + parts[2] : rest;
            String category = "Config (" + layer + ")";
            return new ResourceMeta(resourceDir, category, label, scope, metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 3: Perspective View
        String perspectiveViews = "com.inductiveautomation.perspective/views/";
        if (inner.startsWith(perspectiveViews)) {
            String dir = parentDir(p);
            String rel = stripPrefix(parentDir(inner), perspectiveViews);
            String name = rel.isBlank() ? inner : rel;
            if (projectPrefix != null) {
                name = projectPrefix + " / " + name;
            }
            return new ResourceMeta(dir, "Perspective View", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 4: Perspective Styles / Session Props / Page Config
        String perspectiveRoot = "com.inductiveautomation.perspective/";
        if (inner.startsWith(perspectiveRoot)) {
            String dir = parentDir(p);
            String name = stripPrefix(parentDir(inner), perspectiveRoot);
            if (name.isBlank()) name = stripPrefix(inner, perspectiveRoot);
            if (projectPrefix != null) name = projectPrefix + " / " + name;
            return new ResourceMeta(dir, "Perspective", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 5: Python Script Library
        String scriptPrefix = "ignition/script-python/";
        if (inner.startsWith(scriptPrefix)) {
            String dir = parentDir(p);
            String name = stripPrefix(parentDir(inner), scriptPrefix);
            if (name.isBlank()) name = stripPrefix(inner, scriptPrefix);
            if (projectPrefix != null) name = projectPrefix + " / " + name;
            return new ResourceMeta(dir, "Script Library", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 6: Named Query
        String nqPrefix = "ignition/named-query/";
        if (inner.startsWith(nqPrefix)) {
            String dir = parentDir(p);
            String name = stripPrefix(parentDir(inner), nqPrefix);
            if (name.isBlank()) name = stripPrefix(inner, nqPrefix);
            if (projectPrefix != null) name = projectPrefix + " / " + name;
            return new ResourceMeta(dir, "Named Query", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 7: Vision Windows / Templates
        String visionWin = "com.inductiveautomation.vision/windows/";
        if (inner.startsWith(visionWin)) {
            String dir = parentDir(p);
            String name = stripPrefix(parentDir(inner), visionWin);
            if (projectPrefix != null) name = projectPrefix + " / " + name;
            return new ResourceMeta(dir, "Vision Window", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }
        String visionTpl = "com.inductiveautomation.vision/templates/";
        if (inner.startsWith(visionTpl)) {
            String dir = parentDir(p);
            String name = stripPrefix(parentDir(inner), visionTpl);
            if (projectPrefix != null) name = projectPrefix + " / " + name;
            return new ResourceMeta(dir, "Vision Template", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Pattern 8: Project metadata (project.json)
        if (inner.equals("project.json")) {
            String key = projectPrefix != null ? "projects/" + projectPrefix : "project.json";
            String name = projectPrefix != null ? projectPrefix + " / project.json" : "project.json";
            return new ResourceMeta(key, "Project Manifest", name, "PROJECT", metadataFile, sensitive, sensitiveReason);
        }

        // Default fallback
        String dir = parentDir(p);
        String key = dir.isBlank() ? p : dir;
        String scope = projectPrefix != null ? "PROJECT" : "OTHER";
        String cat = projectPrefix != null ? "Project Resource" : "Repository File";
        return new ResourceMeta(key, cat, p, scope, metadataFile, sensitive, sensitiveReason);
    }

    /**
     * Enriches raw file changes with resource classification, marks metadata-only files
     * (true only when NO sibling payload file in the same resourceKey changed), and builds ResourceGroups.
     */
    public static ClassifiedChanges classifyAndGroup(List<FileChange> rawFiles, boolean hideMetadataOnly) {
        if (rawFiles == null || rawFiles.isEmpty()) {
            return new ClassifiedChanges(List.of(), List.of(), 0, List.of());
        }

        Set<String> keysWithPayload = new LinkedHashSet<>();
        List<ResourceMeta> metas = new ArrayList<>(rawFiles.size());
        for (FileChange f : rawFiles) {
            ResourceMeta m = classify(f.path());
            metas.add(m);
            if (!m.metadataFile()) {
                keysWithPayload.add(m.resourceKey());
            }
        }

        List<FileChange> enriched = new ArrayList<>(rawFiles.size());
        Map<String, List<FileChange>> grouped = new LinkedHashMap<>();
        Set<String> sensitiveWarnings = new LinkedHashSet<>();
        int hiddenMetadataCount = 0;

        for (int i = 0; i < rawFiles.size(); i++) {
            FileChange raw = rawFiles.get(i);
            ResourceMeta m = metas.get(i);
            boolean metadataOnly = m.metadataFile() && !keysWithPayload.contains(m.resourceKey());
            if (m.sensitive()) {
                sensitiveWarnings.add(normalize(raw.path()) + " — " + m.sensitiveReason());
            }
            FileChange fc = new FileChange(
                normalize(raw.path()),
                raw.oldPath() != null ? normalize(raw.oldPath()) : null,
                raw.status(),
                raw.staged(),
                metadataOnly,
                m.sensitive(),
                m.sensitiveReason(),
                m.resourceKey(),
                m.category(),
                m.displayName(),
                m.scope()
            );

            if (hideMetadataOnly && metadataOnly) {
                hiddenMetadataCount++;
                continue;
            }
            enriched.add(fc);
            grouped.computeIfAbsent(m.resourceKey(), k -> new ArrayList<>()).add(fc);
        }

        List<ResourceGroup> groups = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<FileChange>> entry : grouped.entrySet()) {
            List<FileChange> files = entry.getValue();
            FileChange first = files.get(0);
            int payloadFiles = 0;
            boolean hasSensitive = false;
            boolean hasStaged = false;
            boolean hasUnstaged = false;
            boolean allMetaOnly = true;
            for (FileChange fc : files) {
                if (!isMetadataFile(fc.path())) payloadFiles++;
                if (!fc.metadataOnly()) allMetaOnly = false;
                if (fc.sensitive()) hasSensitive = true;
                if (fc.staged()) hasStaged = true;
                else hasUnstaged = true;
            }
            groups.add(new ResourceGroup(
                entry.getKey(),
                first.resourceCategory(),
                first.resourceDisplayName(),
                first.scope(),
                files.size(),
                payloadFiles,
                allMetaOnly,
                hasSensitive,
                hasStaged,
                hasUnstaged,
                files
            ));
        }

        return new ClassifiedChanges(enriched, groups, hiddenMetadataCount, new ArrayList<>(sensitiveWarnings));
    }

    private static String parentDir(String path) {
        int slash = path.lastIndexOf('/');
        return slash > 0 ? path.substring(0, slash) : "";
    }

    private static String stripPrefix(String value, String prefix) {
        return value.startsWith(prefix) ? value.substring(prefix.length()) : value;
    }

    public record ClassifiedChanges(
        List<FileChange> files,
        List<ResourceGroup> groups,
        int hiddenMetadataCount,
        List<String> sensitiveWarnings
    ) {}
}
