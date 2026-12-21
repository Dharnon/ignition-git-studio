package io.rungsmith.ignition.gitstudio.gateway.engine;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.safe;
import static java.nio.charset.StandardCharsets.UTF_8;

import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.dircache.DirCacheEntry;
import org.eclipse.jgit.lib.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Both engines use the same Git index format. Keep deleted stages distinct from empty files. */
final class MergeConflicts {
    static void requireMerge(Path repo) {
        if (!Files.isRegularFile(repo.resolve(".git/MERGE_HEAD"), LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("No merge in progress");
    }

    private static Map<String, DirCacheEntry[]> stages(Repository db) throws IOException {
        var index = db.readDirCache();
        var paths = new LinkedHashMap<String, DirCacheEntry[]>();
        for (int i = 0; i < index.getEntryCount(); i++) {
            var entry = index.getEntry(i);
            if (entry.getStage() == 0) continue;
            var stages = paths.computeIfAbsent(entry.getPathString(), k -> new DirCacheEntry[4]);
            stages[entry.getStage()] = entry;
        }
        return paths;
    }

    static List<String> paths(Path repo) throws IOException {
        try (var git = Git.open(repo.toFile())) {
            return List.copyOf(stages(git.getRepository()).keySet());
        }
    }

    private static String text(Repository db, DirCacheEntry entry) throws IOException {
        if (entry == null) return null;
        return new String(db.open(entry.getObjectId(), Constants.OBJ_BLOB)
                .getBytes(DiffBuilder.LIMIT), UTF_8);
    }

    static ConflictListResponse list(Path repo, String id) throws IOException {
        var files = new ArrayList<ConflictFile>();
        try (var git = Git.open(repo.toFile())) {
            var db = git.getRepository();
            for (var item : stages(db).entrySet()) {
                var path = item.getKey();
                var meta = IgnitionResourceClassifier.classify(path);
                var entries = item.getValue();
                if (meta.sensitive() || EngineSupport.reserved(path)) {
                    files.add(new ConflictFile(path, meta.category(), meta.displayName(),
                            null, null, null, null, 0));
                    continue;
                }
                byte[] bytes = DiffBuilder.read(safe(repo, path));
                if (bytes.length > DiffBuilder.LIMIT)
                    throw new IOException("Conflict exceeds editor size limit");
                String merged = new String(bytes, UTF_8);
                int blocks = (int) merged.lines().filter(line -> line.startsWith("<<<<<<<")).count();
                files.add(new ConflictFile(path, meta.category(), meta.displayName(),
                        text(db, entries[1]), text(db, entries[2]), text(db, entries[3]), merged, blocks));
            }
            return new ConflictListResponse(id, db.readMergeHeads() != null, files);
        }
    }

    static int resolve(GitEngine engine, Path repo, String path, String strategy, String content)
            throws Exception {
        Path file = safe(repo, path);
        requireMerge(repo);
        try (var git = Git.open(repo.toFile())) {
            var db = git.getRepository();
            var entries = stages(db).get(path);
            if (entries == null) throw new IllegalArgumentException("Path is not conflicted");
            var selected = switch (EngineSupport.required(strategy)) {
                case "OURS" -> entries[2];
                case "THEIRS" -> entries[3];
                case "MANUAL" -> {
                    if (content == null) throw new IllegalArgumentException("Missing manual content");
                    yield null;
                }
                default -> throw new IllegalArgumentException("Invalid conflict strategy");
            };
            for (var entry : entries)
                if (entry != null && !FileMode.REGULAR_FILE.equals(entry.getFileMode())
                        && !FileMode.EXECUTABLE_FILE.equals(entry.getFileMode()))
                    throw new IllegalArgumentException("Only regular files can be resolved");
            if (selected == null && !strategy.equals("MANUAL")) {
                Files.deleteIfExists(file);
                git.rm().setCached(true).addFilepattern(path).call();
            } else {
                Files.createDirectories(file.getParent());
                if (selected == null) Files.writeString(file, content);
                else {
                    try (var input = db.open(selected.getObjectId()).openStream()) {
                        Files.copy(input, file, StandardCopyOption.REPLACE_EXISTING);
                    }
                    if (FileMode.EXECUTABLE_FILE.equals(selected.getFileMode()))
                        file.toFile().setExecutable(true, false);
                }
                engine.stage(repo, List.of(path));
            }
            return stages(db).size();
        }
    }
}
