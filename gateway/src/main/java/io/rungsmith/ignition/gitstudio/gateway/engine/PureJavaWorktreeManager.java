package io.rungsmith.ignition.gitstudio.gateway.engine;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.dircache.*;
import org.eclipse.jgit.lib.*;
import org.eclipse.jgit.merge.MergeStrategy;
import org.eclipse.jgit.merge.Merger;
import org.eclipse.jgit.merge.ResolveMerger;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.FileTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;

public final class PureJavaWorktreeManager {
    private static Path admin(Path repo) {
        Path dir = repo.resolve(".git/worktrees");
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(dir.getParent()))
            throw new IllegalArgumentException("Invalid Git metadata");
        return dir;
    }

    private static Path path(Path dir) throws IOException {
        return dir.resolve(Files.readString(dir.resolve("gitdir")).stripTrailing())
                .toAbsolutePath()
                .normalize()
                .getParent();
    }

    static Path linked(Path repo, Path tree) throws IOException {
        Path root = tree.toAbsolutePath().normalize();
        Path marker = root.resolve(".git");
        if (root.equals(repo.toAbsolutePath().normalize())
                || !Files.isRegularFile(marker, NOFOLLOW_LINKS)
                || !root.equals(root.toRealPath()))
            throw new IllegalArgumentException("Expected linked worktree");
        String content = Files.readString(marker).stripTrailing();
        if (!content.startsWith("gitdir: "))
            throw new IllegalArgumentException("Invalid worktree marker");
        Path dir = root.resolve(content.substring(8)).normalize();
        if (!admin(repo).toAbsolutePath().normalize().equals(dir.getParent())
                || !Files.isDirectory(dir, NOFOLLOW_LINKS)
                || !root.equals(path(dir)))
            throw new IllegalArgumentException("Unregistered worktree");
        return dir;
    }

    // JGit 7.1 does not resolve commondir for all operations. Bind a private index
    // and working directory to the main object database, passing the linked HEAD explicitly.
    private Repository open(Path repo, Path tree, Path dir) throws IOException {
        return new FileRepositoryBuilder()
                .setGitDir(repo.resolve(".git").toFile())
                .setWorkTree(tree.toFile())
                .setIndexFile(dir.resolve("index").toFile())
                .setMustExist(true)
                .build();
    }

    private WorktreeInfo info(Path repo, Path dir, boolean main) throws Exception {
        Path root = main ? repo.toAbsolutePath().normalize() : path(dir);
        String head = Files.readString(dir.resolve("HEAD")).trim();
        String branch = head.startsWith("ref: refs/heads/") ? head.substring(16) : null;
        boolean missing = !Files.isRegularFile(root.resolve(".git"), NOFOLLOW_LINKS) && !main;
        Path lock = dir.resolve("locked");
        boolean locked = Files.isRegularFile(lock, NOFOLLOW_LINKS);
        int dirty = 0;
        String sha;
        try (var db = open(repo, root, dir)) {
            var id = db.resolve(branch == null ? head : "refs/heads/" + branch);
            sha = id == null ? null : id.name();
            if (!missing) {
                if (!main) linked(repo, root);
                dirty = dirtyPaths(db, id).size();
            }
        }
        return new WorktreeInfo(
                (main ? root : dir).getFileName().toString(),
                root.toString(),
                branch,
                sha,
                shortId(sha),
                main,
                branch == null,
                locked,
                locked ? Files.readString(lock).strip() : null,
                missing,
                dirty);
    }

    private static List<String> dirtyPaths(Repository db, ObjectId id) throws IOException {
        var diff = new IndexDiff(db, id, new FileTreeIterator(db));
        diff.diff();
        var paths = new TreeSet<String>();
        for (var changes : List.of(diff.getAdded(), diff.getChanged(), diff.getRemoved(),
                diff.getMissing(), diff.getModified(), diff.getUntracked(), diff.getConflicting()))
            paths.addAll(changes);
        return List.copyOf(paths);
    }

    public Path resolveWorktreeAdminDir(Path repo, Path tree) throws IOException {
        return linked(repo, tree);
    }

    public AgentWorktreeMeta readAgentMeta(Path repo, Path tree) throws IOException {
        Path file = linked(repo, tree).resolve("git-studio-agent.json");
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return null;
        return GitJson.fromJson(Files.readString(file), AgentWorktreeMeta.class);
    }

    public void writeAgentMeta(Path repo, Path tree, AgentWorktreeMeta meta) throws IOException {
        Path dir = linked(repo, tree);
        Path tmp = Files.createTempFile(dir, "agent-", ".tmp");
        try {
            Files.writeString(tmp, GitJson.toJson(meta));
            Files.move(tmp, dir.resolve("git-studio-agent.json"),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static String linkedHead(Path dir) throws IOException {
        String head = Files.readString(dir.resolve("HEAD")).strip();
        if (head.startsWith("ref: refs/heads/") && Repository.isValidRefName(head.substring(5)))
            return head.substring(5);
        if (ObjectId.isId(head)) return head;
        throw new IllegalArgumentException("Invalid linked HEAD");
    }

    private static void checkBranch(Repository db, String target) throws IOException {
        if (target.startsWith("refs/heads/")) {
            Ref branch = db.exactRef(target);
            if (target.equals(db.getFullBranch()) || branch != null && branch.isSymbolic())
                throw new IllegalArgumentException("Cannot commit to live or symbolic branch");
        }
    }

    public List<String> listWorktreeDirtyPaths(Path repo, Path tree) throws IOException {
        Path dir = linked(repo, tree);
        try (var db = open(repo, tree, dir)) {
            return dirtyPaths(db, db.resolve(linkedHead(dir)));
        }
    }

    public String commitInWorktree(Path repo, Path tree, String message, String name, String email)
            throws Exception {
        required(message);
        Path dir = linked(repo, tree);
        String target = linkedHead(dir);
        try (var db = open(repo, tree, dir);
                var walk = new RevWalk(db);
                var inserter = db.newObjectInserter()) {
            checkBranch(db, target);
            var parent = db.resolve(target);
            // AddCommand uses FileTreeIterator and the private index. CommitCommand would
            // update the main repository's HEAD, so write the commit and linked ref explicitly.
            Git.wrap(db).add().setUpdate(true).addFilepattern(".").call();
            var index = Git.wrap(db).add().addFilepattern(".").call();
            var treeId = index.writeTree(inserter);
            if (parent != null && treeId.equals(walk.parseCommit(parent).getTree()))
                throw new IllegalStateException("Nothing to commit");
            var commit = new CommitBuilder();
            commit.setTreeId(treeId);
            if (parent != null) commit.setParentId(parent);
            var committer = new PersonIdent(db);
            commit.setCommitter(committer);
            commit.setAuthor(new PersonIdent(or(name, committer.getName()),
                    or(email, committer.getEmailAddress())));
            commit.setMessage(message);
            var id = inserter.insert(commit);
            inserter.flush();
            if (target.startsWith("refs/heads/")) {
                var update = db.updateRef(target);
                update.setExpectedOldObjectId(parent == null ? ObjectId.zeroId() : parent);
                update.setNewObjectId(id);
                update.setRefLogMessage("commit: " + message.lines().findFirst().orElse(""), false);
                var result = update.update();
                if (result != RefUpdate.Result.NEW && result != RefUpdate.Result.FAST_FORWARD)
                    throw new IOException("Cannot update worktree branch: " + result);
            } else {
                Path lock = Files.createFile(dir.resolve("HEAD.lock"));
                try {
                    if (!target.equals(linkedHead(dir))) throw new IOException("Linked HEAD moved");
                    Files.writeString(lock, id.name() + "\n");
                    Files.move(lock, dir.resolve("HEAD"),
                            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(lock);
                }
            }
            return id.name();
        }
    }

    public static void createBackupRef(Path repo, String refName, String sha) throws IOException {
        required(refName);
        if (!refName.startsWith("refs/git-studio/backups/") || !Repository.isValidRefName(refName)) {
            throw new IllegalArgumentException("Invalid backup ref name");
        }
        try (var git = Git.open(repo.toFile())) {
            var db = git.getRepository();
            var id = db.resolve(ref(sha) + "^{commit}");
            if (id == null) throw new IllegalArgumentException("Unknown backup commit");
            var update = db.updateRef(refName);
            update.setNewObjectId(id);
            update.setForceUpdate(true);
            var res = update.update();
            if (res != RefUpdate.Result.NEW && res != RefUpdate.Result.FORCED
                    && res != RefUpdate.Result.FAST_FORWARD && res != RefUpdate.Result.NO_CHANGE) {
                throw new IOException("Could not create backup ref: " + res);
            }
        }
    }

    public MergePreviewResult mergePreview(
            Path repo,
            Path tree,
            List<WorktreeInfo> siblings,
            Map<String, AgentWorktreeMeta> metas) throws Exception {
        Path dir = linked(repo, tree);
        Path normTree = tree.toAbsolutePath().normalize();
        try (var git = Git.open(repo.toFile());
                var walk = new RevWalk(git.getRepository())) {
            var db = git.getRepository();
            var liveHead = db.resolve("HEAD");
            var wtHead = db.resolve(linkedHead(dir));
            if (liveHead == null || wtHead == null) {
                return new MergePreviewResult(true, null,
                        liveHead == null ? null : liveHead.name(),
                        wtHead == null ? null : wtHead.name(),
                        List.of(), List.of());
            }

            RevCommit liveCommit = walk.parseCommit(liveHead);
            RevCommit wtCommit = walk.parseCommit(wtHead);

            String mergeBaseSha = null;
            walk.setRevFilter(RevFilter.MERGE_BASE);
            walk.markStart(liveCommit);
            walk.markStart(wtCommit);
            RevCommit baseCommit = walk.next();
            if (baseCommit != null) mergeBaseSha = baseCommit.name();

            // Pure in-core 3-way merge: never touches live working tree or index.
            Merger merger = MergeStrategy.RECURSIVE.newMerger(db, true);
            boolean merged = merger.merge(liveHead, wtHead);
            List<String> conflictPaths;
            if (merged) {
                conflictPaths = List.of();
            } else if (merger instanceof ResolveMerger rm && rm.getUnmergedPaths() != null
                    && !rm.getUnmergedPaths().isEmpty()) {
                conflictPaths = rm.getUnmergedPaths().stream().distinct().sorted().toList();
            } else {
                conflictPaths = List.of("<merge-conflict>");
            }

            String wtKey = normTree.toString();
            AgentWorktreeMeta myMeta = metas == null ? null : metas.get(wtKey);
            Set<String> myKeys = collectWorktreeResourceKeys(repo, normTree, db, myMeta, mergeBaseSha, wtHead);

            Set<String> overlaps = new TreeSet<>();
            if (siblings != null) {
                for (var sibling : siblings) {
                    if (sibling == null || sibling.main() || sibling.prunable()) continue;
                    Path sibPath = Path.of(sibling.path()).toAbsolutePath().normalize();
                    if (sibPath.equals(normTree)) continue;
                    AgentWorktreeMeta sibMeta = metas == null ? null : metas.get(sibPath.toString());
                    if (sibMeta != null && ("MERGED".equals(sibMeta.status())
                            || "ABANDONED".equals(sibMeta.status()))) {
                        continue;
                    }
                    ObjectId sibHead = sibling.headSha() != null ? ObjectId.fromString(sibling.headSha()) : null;
                    String sibBase = sibMeta != null && sibMeta.baseSha() != null ? sibMeta.baseSha() : mergeBaseSha;
                    Set<String> sibKeys = collectWorktreeResourceKeys(repo, sibPath, db, sibMeta, sibBase, sibHead);
                    for (String k : myKeys) {
                        for (String sk : sibKeys) {
                            if (k.equals(sk) || k.startsWith(sk + "/") || sk.startsWith(k + "/")) {
                                overlaps.add(k);
                            }
                        }
                    }
                }
            }

            return new MergePreviewResult(
                    conflictPaths.isEmpty(),
                    mergeBaseSha,
                    liveHead.name(),
                    wtHead.name(),
                    conflictPaths,
                    List.copyOf(overlaps));
        }
    }

    private Set<String> collectWorktreeResourceKeys(
            Path repo,
            Path tree,
            Repository db,
            AgentWorktreeMeta meta,
            String baseSha,
            ObjectId headId) {
        Set<String> keys = new TreeSet<>();
        if (meta != null && meta.reservedResources() != null) {
            for (String r : meta.reservedResources()) {
                if (r != null && !r.isBlank()) keys.add(IgnitionResourceClassifier.normalize(r));
            }
        }
        try {
            if (headId != null && baseSha != null && !baseSha.isBlank()) {
                ObjectId baseId = db.resolve(baseSha + "^{commit}");
                if (baseId != null && !baseId.equals(headId)) {
                    try (var walk = new RevWalk(db);
                            var fmt = new DiffFormatter(OutputStream.nullOutputStream())) {
                        fmt.setRepository(db);
                        var baseCommit = walk.parseCommit(baseId);
                        var headCommit = walk.parseCommit(headId);
                        for (var entry : fmt.scan(baseCommit.getTree(), headCommit.getTree())) {
                            String p = entry.getChangeType() == DiffEntry.ChangeType.DELETE
                                    ? entry.getOldPath() : entry.getNewPath();
                            keys.add(resourceKeyForPath(p));
                        }
                    }
                }
            }
            for (String dirty : listWorktreeDirtyPaths(repo, tree)) {
                keys.add(resourceKeyForPath(dirty));
            }
        } catch (Exception ignored) {
            // Best-effort overlap detection.
        }
        return keys;
    }

    private static String resourceKeyForPath(String relPath) {
        String p = IgnitionResourceClassifier.normalize(relPath);
        var meta = IgnitionResourceClassifier.classify(p);
        return meta.category().equals("Project Manifest") || meta.scope().equals("OTHER")
                ? p : meta.resourceKey();
    }

    public int aheadOfBase(Path repo, WorktreeInfo wt, String base) throws IOException {
        if (base == null || base.isBlank() || wt.headSha() == null) return 0;
        try (var git = Git.open(repo.toFile()); var walk = new RevWalk(git.getRepository())) {
            var id = git.getRepository().resolve(ref(base) + "^{commit}");
            if (id == null) return 0;
            walk.markStart(walk.parseCommit(ObjectId.fromString(wt.headSha())));
            walk.markUninteresting(walk.parseCommit(id));
            int count = 0;
            while (walk.next() != null) count++;
            return count;
        }
    }

    // Validate the historical entry too. A directory pathspec can restore an entire subtree.
    static String restoreSource(Path repo, String sha, String path) throws IOException {
        Path dst = safe(repo, path);
        if (IgnitionResourceClassifier.sensitiveReason(path) != null
                || dst.getFileName().toString().startsWith("git-studio-credentials")
                || Files.isDirectory(dst))
            throw new IllegalArgumentException("Unsafe restore path");
        try (var git = Git.open(repo.toFile()); var walk = new RevWalk(git.getRepository())) {
            var db = git.getRepository();
            var id = db.resolve(ref(sha) + "^{commit}");
            if (id == null) throw new IllegalArgumentException("Unknown commit");
            try (var entry = TreeWalk.forPath(db, path, walk.parseCommit(id).getTree())) {
                if (entry == null || (entry.getFileMode(0) != FileMode.REGULAR_FILE
                        && entry.getFileMode(0) != FileMode.EXECUTABLE_FILE))
                    throw new IllegalArgumentException("Expected a regular file in commit");
            }
            return id.name();
        }
    }

    public void restoreFileFromCommit(Path repo, String sha, String path) throws Exception {
        String commit = restoreSource(repo, sha, path);
        try (var git = Git.open(repo.toFile())) {
            git.checkout().setStartPoint(commit).addPath(path).call();
        }
    }

    private List<Path> entries(Path repo) throws IOException {
        if (!Files.isDirectory(admin(repo))) return List.of();
        try (var dirs = Files.list(admin(repo))) {
            return dirs.filter(
                            p ->
                                    Files.isDirectory(p, NOFOLLOW_LINKS)
                                            && Files.isRegularFile(
                                                    p.resolve("gitdir"), NOFOLLOW_LINKS))
                    .sorted()
                    .toList();
        }
    }

    public List<WorktreeInfo> listWorktrees(Path repo) throws Exception {
        List<WorktreeInfo> out = new ArrayList<>();
        if (!Files.isDirectory(repo.resolve(".git"))) return out;
        out.add(info(repo, repo.resolve(".git"), true));
        for (Path dir : entries(repo)) out.add(info(repo, dir, false));
        return out;
    }

    public WorktreeInfo addWorktree(
            Path repo, Path base, String name, String branch, String start, boolean create)
            throws Exception {
        Path root = destination(repo, base, name),
                dir = admin(repo).toAbsolutePath().normalize().resolve(name);
        branch = or(branch, create ? name : null);
        if (branch != null) {
            ref(branch);
            for (var t : listWorktrees(repo))
                if (branch.equals(t.branch()))
                    throw new IllegalArgumentException("Branch already checked out");
        }
        try (var git = Git.open(repo.toFile());
                var walk = new RevWalk(git.getRepository())) {
            var db = git.getRepository();
            var id =
                    db.resolve(
                            !create && branch != null
                                    ? "refs/heads/" + branch
                                    : ref(or(start, "HEAD")));
            if (id == null) throw new IllegalArgumentException("Unknown worktree start point");
            var commit = walk.parseCommit(id);
            Files.createDirectories(dir.getParent());
            Files.createDirectory(dir);
            boolean created = false, branchCreated = false;
            try {
                Files.createDirectory(root);
                created = true;
                if (create) {
                    git.branchCreate().setName(branch).setStartPoint(commit).call();
                    branchCreated = true;
                }
                Files.writeString(dir.resolve("gitdir"), root.resolve(".git") + "\n");
                Files.writeString(dir.resolve("commondir"), "../..\n");
                Files.writeString(
                        dir.resolve("HEAD"),
                        (branch == null ? commit.name() : "ref: refs/heads/" + branch) + "\n");
                Files.writeString(root.resolve(".git"), "gitdir: " + dir + "\n");
                try (var work = open(repo, root, dir)) {
                    DirCache index = work.lockDirCache();
                    try {
                        var checkout = new DirCacheCheckout(work, index, commit.getTree());
                        checkout.setFailOnConflict(true);
                        if (!checkout.checkout()) throw new IOException("Incomplete checkout");
                    } finally {
                        index.unlock();
                    }
                }
                return info(repo, dir, false);
            } catch (Exception e) {
                if (created) delete(root);
                delete(dir);
                if (branchCreated) git.branchDelete().setBranchNames(branch).setForce(true).call();
                throw e;
            }
        }
    }

    private static void delete(Path root) throws IOException {
        try (var stream = Files.walk(root)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }

    public void removeWorktree(Path repo, Path tree, boolean force) throws Exception {
        Path dir = linked(repo, tree);
        var wt = info(repo, dir, false);
        if (!force && (wt.locked() || wt.dirtyCount() > 0))
            throw new IllegalStateException("Worktree is locked or dirty");
        delete(tree);
        delete(dir);
    }

    public void lockWorktree(Path repo, Path tree, String reason) throws Exception {
        Files.writeString(
                linked(repo, tree).resolve("locked"),
                or(reason, "") + "\n",
                StandardOpenOption.CREATE_NEW);
    }

    public void unlockWorktree(Path repo, Path tree) throws Exception {
        Files.delete(linked(repo, tree).resolve("locked"));
    }

    public int pruneWorktrees(Path repo) throws Exception {
        int count = 0;
        for (var dir : entries(repo))
            if (!Files.exists(dir.resolve("locked"))
                    && Files.notExists(path(dir).resolve(".git"))) {
                delete(dir);
                count++;
            }
        return count;
    }

    private record Resource(
            IgnitionResourceClassifier.ResourceMeta meta, Map<String, String> hashes) {}

    private Map<String, Resource> resources(Path root) throws Exception {
        Map<String, Resource> out = new TreeMap<>();
        var digest = MessageDigest.getInstance("SHA-256");
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path p, BasicFileAttributes a) {
                        return !p.equals(root)
                                        && Set.of(".git", ".resources", "git-worktrees")
                                                .contains(p.getFileName().toString())
                                ? FileVisitResult.SKIP_SUBTREE
                                : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes a)
                            throws IOException {
                        if (!a.isRegularFile() || file.getFileName().toString().equals(".git"))
                            return FileVisitResult.CONTINUE;
                        String p =
                                IgnitionResourceClassifier.normalize(
                                        root.relativize(file).toString());
                        var meta = IgnitionResourceClassifier.classify(p);
                        if (meta.sensitive()) return FileVisitResult.CONTINUE;
                        String key =
                                meta.category().equals("Project Manifest")
                                                || meta.scope().equals("OTHER")
                                        ? p
                                        : meta.resourceKey();
                        try (var in =
                                new java.security.DigestInputStream(
                                        Files.newInputStream(file), digest)) {
                            in.transferTo(OutputStream.nullOutputStream());
                        }
                        out.computeIfAbsent(key, k -> new Resource(meta, new HashMap<>()))
                                .hashes()
                                .put(p, HexFormat.of().formatHex(digest.digest()));
                        return FileVisitResult.CONTINUE;
                    }
                });
        return out;
    }

    public List<WorktreeResourceInfo> listWorktreeResources(Path repo, Path tree) throws Exception {
        linked(repo, tree);
        var live = resources(repo);
        var work = resources(tree);
        Set<String> keys = new TreeSet<>(work.keySet());
        keys.addAll(live.keySet());
        List<WorktreeResourceInfo> result = new ArrayList<>();
        for (String key : keys) {
            Resource a = live.get(key), b = work.get(key), r = b == null ? a : b;
            var m = r.meta();
            result.add(
                    new WorktreeResourceInfo(
                            key,
                            m.category(),
                            m.displayName(),
                            m.scope(),
                            key,
                            r.hashes().size(),
                            a == null
                                    ? "ONLY_IN_WORKTREE"
                                    : b == null
                                            ? "ONLY_IN_LIVE"
                                            : a.hashes().equals(b.hashes()) ? "SAME" : "MODIFIED"));
        }
        return result;
    }

    public DiffResponse diffWorktreeResource(Path repo, String id, Path tree, String relative)
            throws Exception {
        linked(repo, tree);
        Path a = safe(repo, relative), b = safe(tree, relative);
        if (Files.isDirectory(a) || Files.isDirectory(b)) {
            Comparator<String> payloadFirst = Comparator
                    .<String>comparingInt(n -> {
                        String leaf = Path.of(n).getFileName().toString().toLowerCase(Locale.ROOT);
                        if (leaf.equals("view.json") || leaf.equals("config.json") || leaf.equals("tags.json")) return 0;
                        if (leaf.equals("code.py") || leaf.equals("query.sql") || leaf.equals("style.json")) return 1;
                        if (leaf.equals("resource.json")) return 3;
                        return 2;
                    })
                    .thenComparing(Comparator.naturalOrder());
            var names = new TreeSet<>(payloadFirst);
            for (Path dir : List.of(a, b))
                if (Files.isDirectory(dir))
                    try (var files = Files.walk(dir)) {
                        files.filter(p -> Files.isRegularFile(p, NOFOLLOW_LINKS))
                                .forEach(p -> names.add(dir.relativize(p).toString()));
                    }
            for (String child : names) {
                Path x = safe(a, child), y = safe(b, child);
                if (!Files.exists(x) || !Files.exists(y) || Files.mismatch(x, y) != -1)
                    return diffWorktreeResource(repo, id, tree, relative + "/" + child);
            }
        }
        return DiffBuilder.build(
                id, relative, "Live", "Worktree", DiffBuilder.read(a), DiffBuilder.read(b));
    }
}
