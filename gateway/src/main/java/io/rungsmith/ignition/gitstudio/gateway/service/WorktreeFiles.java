package io.rungsmith.ignition.gitstudio.gateway.service;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceValidator;
import io.rungsmith.ignition.gitstudio.common.ignition.SecretContentScanner;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

final class WorktreeFiles {
    static final int LIMIT = 512 * 1024;
    static final int DEFAULT_PAGE_LIMIT = 200;
    static final int MAX_PAGE_LIMIT = 500;
    static final int MAX_WALKED_ENTRIES = 5000;

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "ico", "pdf", "zip", "jar", "modl", "class",
            "woff", "woff2", "ttf", "otf", "bin", "db", "sqlite", "idb", "exe", "so", "dll");

    private WorktreeFiles() {}

    static boolean blocked(String path) {
        for (Path part : Path.of(path)) {
            String name = part.toString();
            if (reserved(name) || name.equalsIgnoreCase(".git") || name.equalsIgnoreCase(".resources")
                    || name.equalsIgnoreCase(Constants.WORKTREES_DIR_NAME)) return true;
        }
        return IgnitionResourceClassifier.sensitiveReason(path) != null;
    }

    private static ActionResponse sensitive(String path) {
        return new ActionResponse(false, "Sensitive or reserved file", "WARNING_SENSITIVE",
                null, false, List.of(), List.of(path));
    }

    private static byte[] bytes(Path file, int limit) throws IOException {
        try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            return in.readNBytes(limit);
        }
    }

    static boolean binary(byte[] data) {
        for (byte b : data) if (b == 0) return true;
        return false;
    }

    static boolean isBinaryExtension(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash || dot == path.length() - 1) return false;
        return BINARY_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    static WorktreeFilePage list(Path root, String prefix, int offset, int limit) throws IOException {
        if (prefix != null) safe(root, prefix);
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.min(MAX_PAGE_LIMIT, Math.max(1, limit <= 0 ? DEFAULT_PAGE_LIMIT : limit));
        List<WorktreeFileEntry> matched = new ArrayList<>();
        boolean[] walkedTruncated = {false};
        int[] walkedCount = {0};

        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            private String relative(Path file) {
                return root.relativize(file).toString().replace(File.separatorChar, '/');
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return !dir.equals(root) && blocked(relative(dir) + "/")
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                String path = relative(file);
                if (blocked(path)) return FileVisitResult.CONTINUE;
                walkedCount[0]++;
                if (walkedCount[0] > MAX_WALKED_ENTRIES) {
                    walkedTruncated[0] = true;
                    return FileVisitResult.TERMINATE;
                }
                if (prefix == null || path.startsWith(prefix)) {
                    matched.add(new WorktreeFileEntry(path, attrs.size(),
                            IgnitionResourceClassifier.classify(path).category(),
                            isBinaryExtension(path)));
                }
                return FileVisitResult.CONTINUE;
            }
        });

        matched.sort(Comparator.comparing(WorktreeFileEntry::path));
        int total = matched.size();
        int from = Math.min(safeOffset, total);
        int to = Math.min(total, from + safeLimit);
        List<WorktreeFileEntry> page = matched.subList(from, to).stream().toList();
        boolean truncated = walkedTruncated[0] || to < total;
        return new WorktreeFilePage(page, safeOffset, safeLimit, total, truncated);
    }

    private static Path regularFile(Path root, String path) {
        if (path.endsWith("/")) throw new IllegalArgumentException("Expected a file path");
        Path file = safe(root, path);
        if (Files.exists(file, NOFOLLOW_LINKS) && !Files.isRegularFile(file, NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Expected a regular file");
        return file;
    }

    private static void checkSize(long size) {
        if (size > LIMIT) throw new IllegalArgumentException("File exceeds 512 KiB");
    }

    static WorktreeFileContent read(Path root, String path) throws IOException {
        if (blocked(path)) throw new IllegalArgumentException("Sensitive or reserved file");
        Path file = regularFile(root, path);
        if (Files.notExists(file, NOFOLLOW_LINKS))
            return new WorktreeFileContent(root.toString(), path, "", false, false, 0);
        checkSize(Files.size(file));
        byte[] data = bytes(file, LIMIT + 1);
        checkSize(data.length);
        boolean binary = binary(data);
        return new WorktreeFileContent(root.toString(), path,
                binary ? "" : new String(data, UTF_8), true, binary, data.length);
    }

    static ActionResponse secretResponse(List<SecretFinding> findings, List<String> paths) {
        String summary = findings.stream()
                .map(f -> f.rule() + " at " + f.path() + ":" + f.line())
                .limit(5)
                .collect(java.util.stream.Collectors.joining(", "));
        return new ActionResponse(
                false,
                "Secret content detected (" + summary + ")",
                "SECRET_DETECTED",
                GitJson.toJson(findings),
                false,
                List.of(),
                paths);
    }

    static ActionResponse validateContent(String path, String content, Collection<String> siblingFileNames) {
        ValidationReport report = IgnitionResourceValidator.validateFile(path, content, siblingFileNames);
        if (report.valid()) return null;
        boolean syntax = report.issues().stream().anyMatch(i -> i.rule().startsWith("JSON_"));
        ValidationIssue first = report.issues().get(0);
        String prefix = syntax ? "Invalid JSON syntax: " : "Validation failed: ";
        return new ActionResponse(
                false,
                prefix + first.message(),
                syntax ? "INVALID_JSON" : "VALIDATION_FAILED",
                GitJson.toJson(report),
                false,
                List.of(),
                List.of(path));
    }

    static ActionResponse validateJson(String path, String content) {
        return validateContent(path, content, null);
    }

    static Set<String> listSiblingFileNames(Path file) {
        Path parent = file.getParent();
        if (parent == null || !Files.isDirectory(parent, NOFOLLOW_LINKS)) return Set.of();
        Set<String> names = new LinkedHashSet<>();
        try (var stream = Files.list(parent)) {
            stream.filter(p -> Files.isRegularFile(p, NOFOLLOW_LINKS))
                    .forEach(p -> names.add(p.getFileName().toString()));
        } catch (IOException ignored) {
            return Set.of();
        }
        return names;
    }

    static ActionResponse write(
            Path root,
            String path,
            String content,
            boolean agentCaller,
            boolean allowDraftInvalidJson) throws IOException {
        if (blocked(path)) return sensitive(path);
        Path file = regularFile(root, path);
        if (agentCaller && !IgnitionResourceValidator.isAllowedAgentResourcePath(path)) {
            return new ActionResponse(
                    false,
                    "Path is not an allowed Ignition resource path",
                    "PATH_NOT_ALLOWED",
                    null,
                    false,
                    List.of(),
                    List.of(path));
        }
        if (content == null) throw new IllegalArgumentException("Missing content");
        byte[] data = content.getBytes(UTF_8);
        checkSize(data.length);

        // Secret scanning is always enforced and cannot be bypassed.
        var secrets = SecretContentScanner.scan(path, content);
        if (!secrets.isEmpty()) {
            return secretResponse(secrets, List.of(path));
        }

        if (!allowDraftInvalidJson) {
            Set<String> siblings = listSiblingFileNames(file);
            var invalid = validateContent(path, content, siblings);
            if (invalid != null) return invalid;
        }

        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), ".git-studio-", ".tmp");
        try {
            Files.write(tmp, data);
            try {
                Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        return null;
    }

    static ActionResponse delete(Path root, String path, boolean agentCaller) throws IOException {
        if (blocked(path)) return sensitive(path);
        Path file = regularFile(root, path);
        if (agentCaller && !IgnitionResourceValidator.isAllowedAgentResourcePath(path)) {
            return new ActionResponse(
                    false,
                    "Path is not an allowed Ignition resource path",
                    "PATH_NOT_ALLOWED",
                    null,
                    false,
                    List.of(),
                    List.of(path));
        }
        Files.deleteIfExists(file);
        return null;
    }
}
