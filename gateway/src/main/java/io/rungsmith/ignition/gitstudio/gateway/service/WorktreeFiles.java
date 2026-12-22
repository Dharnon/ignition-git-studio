package io.rungsmith.ignition.gitstudio.gateway.service;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

import com.inductiveautomation.ignition.common.gson.JsonParseException;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import com.inductiveautomation.ignition.common.gson.stream.JsonReader;
import com.inductiveautomation.ignition.common.gson.stream.JsonToken;

import io.rungsmith.ignition.gitstudio.common.Constants;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

final class WorktreeFiles {
    private static final int LIMIT = 512 * 1024;

    private WorktreeFiles() {}

    private static boolean blocked(String path) {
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

    private static boolean binary(byte[] data) {
        for (byte b : data) if (b == 0) return true;
        return false;
    }

    static List<WorktreeFileEntry> list(Path root, String prefix) throws IOException {
        if (prefix != null) safe(root, prefix);
        List<WorktreeFileEntry> result = new ArrayList<>();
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
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String path = relative(file);
                if (attrs.isRegularFile() && (prefix == null || path.startsWith(prefix)) && !blocked(path)) {
                    result.add(new WorktreeFileEntry(path, attrs.size(),
                            IgnitionResourceClassifier.classify(path).category(),
                            binary(bytes(file, 8192))));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        result.sort(Comparator.comparing(WorktreeFileEntry::path));
        return result;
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

    static ActionResponse validateJson(String path, String content) {
        if (!path.toLowerCase(Locale.ROOT).endsWith(".json")) return null;
        try {
            if (content == null || content.isBlank()) throw new JsonParseException("Empty JSON");
            // Ignition's Gson parseString is lenient about comments and unquoted names.
            try (var reader = new JsonReader(new StringReader(content))) {
                reader.skipValue();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw new JsonParseException("Trailing data");
            }
            JsonParser.parseString(content);
            return null;
        } catch (IOException | JsonParseException ex) {
            return new ActionResponse(false, "Invalid JSON syntax: " + GitStudioService.safeMessage(ex),
                    "INVALID_JSON", null, false, List.of(), List.of());
        }
    }

    static ActionResponse write(Path root, String path, String content, boolean allowInvalidJson)
            throws IOException {
        if (blocked(path)) return sensitive(path);
        Path file = regularFile(root, path);
        if (content == null) throw new IllegalArgumentException("Missing content");
        byte[] data = content.getBytes(UTF_8);
        checkSize(data.length);
        if (!allowInvalidJson) {
            var invalid = validateJson(path, content);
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

    static ActionResponse delete(Path root, String path) throws IOException {
        if (blocked(path)) return sensitive(path);
        Files.deleteIfExists(regularFile(root, path));
        return null;
    }
}
