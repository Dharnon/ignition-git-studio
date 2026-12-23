package io.rungsmith.ignition.gitstudio.gateway.engine;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;

import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import org.eclipse.jgit.api.*;
import org.eclipse.jgit.diff.*;
import org.eclipse.jgit.lib.*;
import org.eclipse.jgit.revwalk.*;
import org.eclipse.jgit.transport.*;
import org.eclipse.jgit.treewalk.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class JGitEmbeddedEngine implements GitEngine {
    private final PureJavaWorktreeManager trees = new PureJavaWorktreeManager();

    public EngineCapabilities getCapabilities() {
        return new EngineCapabilities(
                "JGIT_EMBEDDED",
                Git.class.getPackage().getImplementationVersion(),
                true,
                false,
                "Pure Java Git");
    }

    public boolean isRepository(Path p) {
        return Files.isRegularFile(p.resolve(".git/HEAD"));
    }

    public void initRepo(Path p, String branch) throws Exception {
        try (var git =
                Git.init()
                        .setDirectory(p.toFile())
                        .setInitialBranch(ref(or(branch, "main")))
                        .call()) {
            var config = git.getRepository().getConfig();
            if (config.getString("user", null, "name") == null)
                config.setString("user", null, "name", "Git Studio");
            if (config.getString("user", null, "email") == null)
                config.setString("user", null, "email", "git-studio@localhost");
            config.save();
        }
    }

    private Git open(Path p) throws IOException {
        if (!isRepository(p)) throw new IllegalArgumentException("Uninitialized repository");
        return Git.open(p.toFile());
    }

    private String head(Repository db) throws IOException {
        var id = db.resolve("HEAD");
        return id == null ? null : id.name();
    }

    private String branch(Repository db) throws IOException {
        return db.getFullBranch() != null && db.getFullBranch().startsWith("refs/heads/")
                ? db.getBranch()
                : null;
    }

    private String upstream(Repository db, String branch) {
        if (branch == null) return null;
        String name = new BranchConfig(db.getConfig(), branch).getTrackingBranch();
        return name == null ? null : Repository.shortenRefName(name);
    }

    public StatusResponse getStatus(Path p, String id, boolean hide, boolean protect, int count)
            throws Exception {
        List<FileChange> files = new ArrayList<>();
        if (!isRepository(p))
            return status(p, id, hide, protect, count, null, null, null, 0, 0, files);
        try (var g = open(p)) {
            var db = g.getRepository();
            var s = g.status().call();
            s.getAdded().forEach(x -> files.add(change(x, null, "ADDED", true)));
            s.getChanged().forEach(x -> files.add(change(x, null, "MODIFIED", true)));
            s.getRemoved().forEach(x -> files.add(change(x, null, "DELETED", true)));
            s.getModified().forEach(x -> files.add(change(x, null, "MODIFIED", false)));
            s.getMissing().forEach(x -> files.add(change(x, null, "DELETED", false)));
            s.getUntracked().forEach(x -> files.add(change(x, null, "UNTRACKED", false)));
            s.getConflicting().forEach(x -> files.add(change(x, null, "CONFLICT", false)));
            files.sort(Comparator.comparing(FileChange::path));
            String branch = branch(db);
            var tracking = branch == null ? null : BranchTrackingStatus.of(db, branch);
            return status(
                    p,
                    id,
                    hide,
                    protect,
                    count,
                    branch,
                    head(db),
                    upstream(db, branch),
                    tracking == null ? 0 : tracking.getAheadCount(),
                    tracking == null ? 0 : tracking.getBehindCount(),
                    files);
        }
    }

    private CommitInfo info(RevCommit c, List<RefBadge> refs) {
        var a = c.getAuthorIdent();
        return new CommitInfo(
                c.name(),
                shortId(c.name()),
                Arrays.stream(c.getParents()).map(RevCommit::name).toList(),
                a.getName(),
                a.getEmailAddress(),
                a.getWhenAsInstant().getEpochSecond(),
                c.getShortMessage(),
                c.getFullMessage(),
                refs);
    }

    private ObjectId resolve(Repository db, String name) throws IOException {
        var id = db.resolve(ref(name) + "^{commit}");
        if (id == null) throw new IllegalArgumentException("Unknown commit");
        return id;
    }

    public GraphResponse getGraph(Path p, String id, int limit, String filter, String search)
            throws Exception {
        if (!isRepository(p)) return graph(id, null, null, List.of(), List.of());
        try (var g = open(p);
                var walk = new RevWalk(g.getRepository())) {
            var db = g.getRepository();
            var badges = new HashMap<String, List<RefBadge>>();
            boolean all = filter == null || filter.isBlank();
            walk.sort(RevSort.COMMIT_TIME_DESC);
            walk.sort(RevSort.TOPO, true);
            for (String prefix : List.of("refs/heads/", "refs/remotes/", "refs/tags/")) {
                for (var r : db.getRefDatabase().getRefsByPrefix(prefix)) {
                    var obj = walk.peel(walk.parseAny(r.getObjectId()));
                    if (obj instanceof RevCommit commit) {
                        badges.computeIfAbsent(commit.name(), k -> new ArrayList<>())
                                .add(badge(r.getName()));
                        if (all) walk.markStart(commit);
                    }
                }
            }
            var trees = listWorktrees(p);
            if (all) {
                for (var t : trees)
                    if (t.headSha() != null)
                        walk.markStart(walk.parseCommit(ObjectId.fromString(t.headSha())));
            } else walk.markStart(walk.parseCommit(resolve(db, filter)));
            List<CommitInfo> commits = new ArrayList<>();
            for (var c : walk) {
                var row = info(c, badges.getOrDefault(c.name(), List.of()));
                if (matches(row, search)) commits.add(row);
                if (commits.size() >= limit) break;
            }
            return graph(id, head(db), branch(db), commits, trees);
        }
    }

    public CommitDetailResponse getCommitDetail(Path p, String id, String sha) throws Exception {
        try (var g = open(p);
                var walk = new RevWalk(g.getRepository());
                var fmt = new DiffFormatter(OutputStream.nullOutputStream())) {
            var db = g.getRepository();
            var c = walk.parseCommit(resolve(db, sha));
            fmt.setRepository(db);
            fmt.setDetectRenames(true);
            var parent =
                    c.getParentCount() == 0 ? null : walk.parseCommit(c.getParent(0)).getTree();
            List<FileChange> files = new ArrayList<>();
            int adds = 0, deletes = 0;
            for (var d : fmt.scan(parent, c.getTree())) {
                String path =
                        d.getChangeType() == DiffEntry.ChangeType.DELETE
                                ? d.getOldPath()
                                : d.getNewPath();
                files.add(
                        change(
                                path,
                                d.getChangeType() == DiffEntry.ChangeType.RENAME
                                        ? d.getOldPath()
                                        : null,
                                switch (d.getChangeType()) {
                                    case DELETE -> "DELETED";
                                    case ADD, COPY -> "ADDED";
                                    case RENAME -> "RENAMED";
                                    default -> "MODIFIED";
                                },
                                false));
                for (var e : fmt.toFileHeader(d).toEditList()) {
                    adds += e.getLengthB();
                    deletes += e.getLengthA();
                }
            }
            var classified = IgnitionResourceClassifier.classifyAndGroup(files, false);
            return new CommitDetailResponse(
                    id, info(c, List.of()), classified.files(), classified.groups(), adds, deletes);
        }
    }

    public List<BranchInfo> getBranches(Path p) throws Exception {
        if (!isRepository(p)) return List.of();
        var trees = listWorktrees(p);
        try (var g = open(p);
                var walk = new RevWalk(g.getRepository())) {
            var db = g.getRepository();
            List<BranchInfo> out = new ArrayList<>();
            for (var r : g.branchList().setListMode(ListBranchCommand.ListMode.ALL).call()) {
                boolean remote = r.getName().startsWith("refs/remotes/");
                String name = Repository.shortenRefName(r.getName());
                var tracking = remote ? null : BranchTrackingStatus.of(db, name);
                var c = walk.parseCommit(r.getObjectId());
                out.add(
                        new BranchInfo(
                                name,
                                r.getName(),
                                c.name(),
                                shortId(c.name()),
                                remote,
                                r.getName().equals(db.getFullBranch()),
                                remote ? null : upstream(db, name),
                                tracking == null ? 0 : tracking.getAheadCount(),
                                tracking == null ? 0 : tracking.getBehindCount(),
                                c.getShortMessage(),
                                c.getCommitTime(),
                                remote ? null : worktreeFor(trees, name)));
            }
            return out;
        }
    }

    public void createBranch(Path p, String name, String start, boolean checkout) throws Exception {
        try (var g = open(p)) {
            var cmd = g.branchCreate().setName(ref(name));
            if (start != null && !start.isBlank()) cmd.setStartPoint(ref(start));
            cmd.call();
            if (checkout) g.checkout().setName(name).call();
        }
    }

    private void free(Path p, String name) throws Exception {
        if (worktreeFor(listWorktrees(p), Repository.shortenRefName(ref(name))) != null)
            throw new IllegalStateException("Branch checked out in linked worktree");
    }

    public void checkoutBranch(Path p, String target) throws Exception {
        free(p, target);
        try (var g = open(p)) {
            g.checkout().setName(target).call();
        }
    }

    public void deleteBranch(Path p, String name, boolean force) throws Exception {
        free(p, name);
        try (var g = open(p)) {
            g.branchDelete().setBranchNames(name).setForce(force).call();
        }
    }

    public String mergeBranch(Path p, String name) throws Exception {
        try (var g = open(p)) {
            var result = g.merge().include(resolve(g.getRepository(), name)).call();
            if (result.getMergeStatus() == MergeResult.MergeStatus.CONFLICTING)
                throw new MergeConflictException(MergeConflicts.paths(p));
            if (!result.getMergeStatus().isSuccessful())
                throw new IllegalStateException(result.getMergeStatus().toString());
            return result.getNewHead().name();
        }
    }

    public void abortMerge(Path p) throws Exception {
        MergeConflicts.requireMerge(p);
        try (var git = open(p)) {
            // Restore only index changes and unmerged paths, preserving unrelated working edits.
            var status = git.status().call();
            var paths = new HashSet<>(status.getConflicting());
            paths.addAll(status.getChanged());
            paths.addAll(status.getRemoved());
            paths.addAll(status.getAdded());
            for (String path : paths) safe(p, path);
            if (!paths.isEmpty()) {
                var reset = git.reset().setRef("HEAD");
                paths.forEach(reset::addPath);
                reset.call();
                discard(p, List.copyOf(paths));
            }
            git.getRepository().writeMergeHeads(null);
            git.getRepository().writeMergeCommitMsg(null);
        }
    }

    @Override
    public void resetHard(Path p, String sha) throws Exception {
        try (var git = open(p)) {
            String target = resolve(git.getRepository(), sha).name();
            git.reset().setMode(ResetCommand.ResetType.HARD).setRef(target).call();
            git.getRepository().writeMergeHeads(null);
            git.getRepository().writeMergeCommitMsg(null);
        }
    }

    public void stage(Path p, List<String> paths) throws Exception {
        if (paths.isEmpty()) return;
        try (var g = open(p)) {
            var add = g.add();
            for (String path : paths) add.addFilepattern(path);
            add.call();
        }
    }

    public void unstage(Path p, List<String> paths) throws Exception {
        if (paths.isEmpty()) return;
        try (var g = open(p)) {
            if (head(g.getRepository()) == null) {
                var rm = g.rm().setCached(true);
                paths.forEach(rm::addFilepattern);
                rm.call();
            } else {
                var reset = g.reset();
                paths.forEach(reset::addPath);
                reset.call();
            }
        }
    }

    public void discard(Path p, List<String> paths) throws Exception {
        try (var g = open(p)) {
            var index = g.getRepository().readDirCache();
            for (String path : paths) {
                Path file = safe(p, path);
                if (index.getEntry(path) == null) {
                    if (Files.isRegularFile(file)) Files.delete(file);
                } else g.checkout().addPath(path).call();
            }
        }
    }

    public String commit(Path p, String message, boolean amend, String name, String email)
            throws Exception {
        try (var g = open(p)) {
            var cmd = g.commit().setMessage(required(message)).setAmend(amend);
            if (name != null || email != null)
                cmd.setAuthor(or(name, "Git Studio"), or(email, "git-studio@localhost"));
            return cmd.call().name();
        }
    }

    public String cherryPick(Path p, String sha) throws Exception {
        try (var g = open(p)) {
            var r = g.cherryPick().include(resolve(g.getRepository(), sha)).call();
            if (r.getStatus() != CherryPickResult.CherryPickStatus.OK)
                throw new IllegalStateException("Cherry-pick " + r.getStatus());
            return r.getNewHead().name();
        }
    }

    public String revertCommit(Path p, String sha) throws Exception {
        try (var g = open(p)) {
            var result = g.revert().include(resolve(g.getRepository(), sha)).call();
            if (result == null) throw new IllegalStateException("Revert conflicted");
            return result.name();
        }
    }

    public void createTag(Path p, String name, String target, String message) throws Exception {
        try (var g = open(p);
                var walk = new RevWalk(g.getRepository())) {
            var cmd =
                    g.tag()
                            .setName(ref(name))
                            .setObjectId(
                                    walk.parseCommit(
                                            resolve(g.getRepository(), or(target, "HEAD"))))
                            .setAnnotated(message != null && !message.isBlank());
            if (message != null && !message.isBlank()) cmd.setMessage(message);
            cmd.call();
        }
    }

    private byte[] blob(Repository db, ObjectId id) throws IOException {
        if (id == null) return new byte[0];
        try (var in = db.open(id).openStream()) {
            return in.readNBytes(DiffBuilder.LIMIT + 1);
        }
    }

    private byte[] content(Repository db, RevCommit commit, String path) throws IOException {
        if (commit == null) return new byte[0];
        try (var walk = TreeWalk.forPath(db, path, commit.getTree())) {
            return blob(db, walk == null ? null : walk.getObjectId(0));
        }
    }

    public DiffResponse getDiff(
            Path p, String id, String path, boolean staged, String sha, Path tree)
            throws Exception {
        if (tree != null) return diffWorktreeResource(p, id, tree, path);
        Path file = safe(p, path);
        try (var g = open(p);
                var walk = new RevWalk(g.getRepository())) {
            var db = g.getRepository();
            if (sha != null && !sha.isBlank()) {
                var c = walk.parseCommit(resolve(db, sha));
                var parent = c.getParentCount() == 0 ? null : walk.parseCommit(c.getParent(0));
                return DiffBuilder.build(
                        id, path, sha + "^", sha, content(db, parent, path), content(db, c, path));
            }
            var entry = db.readDirCache().getEntry(path);
            var index = blob(db, entry == null ? null : entry.getObjectId());
            return staged
                    ? DiffBuilder.build(
                            id,
                            path,
                            "HEAD",
                            "Index",
                            content(
                                    db,
                                    head(db) == null ? null : walk.parseCommit(db.resolve("HEAD")),
                                    path),
                            index)
                    : DiffBuilder.build(
                            id, path, "Index", "Working tree", index, DiffBuilder.read(file));
        }
    }

    @Override
    public String commitInWorktree(Path repo, Path tree, String message, String name, String email)
            throws Exception {
        return trees.commitInWorktree(repo, tree, message, name, email);
    }

    @Override
    public List<String> listWorktreeDirtyPaths(Path repo, Path tree) throws Exception {
        return trees.listWorktreeDirtyPaths(repo, tree);
    }

    @Override
    public void restoreFileFromCommit(Path repo, String sha, String path) throws Exception {
        trees.restoreFileFromCommit(repo, sha, path);
    }

    @Override
    public List<WorktreeInfo> listWorktrees(Path repoDir) throws Exception {
        return trees.listWorktrees(repoDir);
    }

    @Override
    public WorktreeInfo addWorktree(
            Path repoDir,
            Path worktreesBase,
            String name,
            String branch,
            String startPoint,
            boolean createBranch)
            throws Exception {
        return trees.addWorktree(repoDir, worktreesBase, name, branch, startPoint, createBranch);
    }

    @Override
    public void removeWorktree(Path repoDir, Path worktreePath, boolean force) throws Exception {
        trees.removeWorktree(repoDir, worktreePath, force);
    }

    @Override
    public void lockWorktree(Path repoDir, Path worktreePath, String reason) throws Exception {
        trees.lockWorktree(repoDir, worktreePath, reason);
    }

    @Override
    public void unlockWorktree(Path repoDir, Path worktreePath) throws Exception {
        trees.unlockWorktree(repoDir, worktreePath);
    }

    @Override
    public int pruneWorktrees(Path repoDir) throws Exception {
        return trees.pruneWorktrees(repoDir);
    }

    @Override
    public List<WorktreeResourceInfo> listWorktreeResources(Path repoDir, Path worktreePath)
            throws Exception {
        return trees.listWorktreeResources(repoDir, worktreePath);
    }

    @Override
    public DiffResponse diffWorktreeResource(
            Path repoDir, String repoId, Path worktreePath, String relativePath) throws Exception {
        return trees.diffWorktreeResource(repoDir, repoId, worktreePath, relativePath);
    }

    public List<StashEntry> listStashes(Path p) throws Exception {
        try (var g = open(p)) {
            List<StashEntry> out = new ArrayList<>();
            for (var c : g.stashList().call())
                out.add(
                        new StashEntry(
                                out.size(),
                                "stash@{" + out.size() + "}",
                                c.name(),
                                c.getShortMessage(),
                                c.getCommitTime()));
            return out;
        }
    }

    public void pushStash(Path p, String msg, boolean include) throws Exception {
        try (var g = open(p)) {
            var cmd = g.stashCreate().setIncludeUntracked(include);
            if (msg != null && !msg.isBlank())
                cmd.setWorkingDirectoryMessage(msg.replace("'", "''").replace("{", "'{'"));
            cmd.call();
        }
    }

    public void popStash(Path p, int i) throws Exception {
        try (var g = open(p)) {
            g.stashApply().setStashRef("stash@{" + i + "}").call();
            g.stashDrop().setStashRef(i).call();
        }
    }

    public void dropStash(Path p, int i) throws Exception {
        try (var g = open(p)) {
            g.stashDrop().setStashRef(i).call();
        }
    }

    public List<RemoteInfo> listRemotes(Path p) throws Exception {
        try (var g = open(p)) {
            List<RemoteInfo> result = new ArrayList<>();
            for (var r : g.remoteList().call()) {
                var fetch = r.getURIs().isEmpty() ? null : cleanUrl(r.getURIs().get(0).toString());
                result.add(
                        new RemoteInfo(
                                r.getName(),
                                fetch,
                                r.getPushURIs().isEmpty()
                                        ? fetch
                                        : cleanUrl(r.getPushURIs().get(0).toString()),
                                false,
                                null));
            }
            return result;
        }
    }

    public void addRemote(Path p, String name, String url) throws Exception {
        try (var g = open(p)) {
            g.remoteAdd().setName(ref(name)).setUri(new URIish(url(url))).call();
        }
    }

    public void removeRemote(Path p, String name) throws Exception {
        try (var g = open(p)) {
            g.remoteRemove().setRemoteName(ref(name)).call();
        }
    }

    private <T> T execute(TransportCommand<?, T> cmd, RemoteAuth auth) throws Exception {
        cmd.setTimeout(120);
        if (auth != null && auth.hasSshKey()) {
            try (var factory = StudioSshConfig.factory(auth)) {
                cmd.setTransportConfigCallback(transport -> {
                    if (transport instanceof SshTransport ssh) ssh.setSshSessionFactory(factory);
                });
                return cmd.call();
            }
        }
        if (auth != null && auth.hasCredentials())
            cmd.setCredentialsProvider(
                    new UsernamePasswordCredentialsProvider(
                            or(auth.username(), "git"), auth.token()));
        return cmd.call();
    }

    public String fetch(Path p, String remote, RemoteAuth a) throws Exception {
        try (var g = open(p)) {
            var cmd = g.fetch().setRemote(ref(remote));
            execute(cmd, a);
            return "Fetched";
        }
    }

    public String pull(Path p, String remote, String branch, RemoteAuth a) throws Exception {
        try (var g = open(p)) {
            var cmd =
                    g.pull()
                            .setRemote(ref(remote))
                            .setRemoteBranchName(ref(or(branch, branch(g.getRepository()))));
            if (!execute(cmd, a).isSuccessful()) throw new IllegalStateException("Pull failed");
            return "Pulled";
        }
    }

    public String push(
            Path p, String remote, String branch, boolean upstream, boolean force, RemoteAuth a)
            throws Exception {
        try (var g = open(p)) {
            var db = g.getRepository();
            branch = ref(or(branch, branch(db)));
            String full = "refs/heads/" + branch;
            var cmd = g.push().setRemote(ref(remote)).setRefSpecs(new RefSpec(full + ":" + full));
            if (force) {
                var expected = db.resolve("refs/remotes/" + remote + "/" + branch);
                if (expected == null)
                    throw new IllegalStateException("Fetch before force-with-lease");
                cmd.setRefLeaseSpecs(new RefLeaseSpec(full, expected.name())).setForce(true);
            }
            for (var r : execute(cmd, a))
                for (var u : r.getRemoteUpdates())
                    if (u.getStatus() != RemoteRefUpdate.Status.OK
                            && u.getStatus() != RemoteRefUpdate.Status.UP_TO_DATE)
                        throw new IllegalStateException("Push " + u.getStatus());
            if (upstream) {
                var config = db.getConfig();
                config.setString("branch", branch, "remote", remote);
                config.setString("branch", branch, "merge", full);
                config.save();
            }
            return "Pushed";
        }
    }
}
