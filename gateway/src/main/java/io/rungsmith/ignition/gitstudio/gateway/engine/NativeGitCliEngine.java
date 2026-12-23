package io.rungsmith.ignition.gitstudio.gateway.engine;

import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.*;

public final class NativeGitCliEngine implements GitEngine {
    private final String version;
    private final PureJavaWorktreeManager trees = new PureJavaWorktreeManager();

    public NativeGitCliEngine() {
        this(probe());
    }

    NativeGitCliEngine(String version) {
        this.version = version;
    }

    public static String probe() {
        try {
            return new String(run(null, 5, null, false, 1024, List.of("--version")), UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    public EngineCapabilities getCapabilities() {
        return new EngineCapabilities("NATIVE_CLI", version, true, true, "System Git");
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static Path temp(String permissions) throws IOException {
        return Files.createTempFile("gitstudio-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(permissions)));
    }

    private static byte[] run(
            Path p, int seconds, RemoteAuth auth, boolean optional, int limit, List<String> args)
            throws Exception {
        List<String> command =
                new ArrayList<>(
                        List.of(
                                "git",
                                "--literal-pathspecs",
                                "-c",
                                "credential.helper=",
                                "-c",
                                "core.hooksPath=/dev/null",
                                "-c",
                                "protocol.ext.allow=never"));
        command.addAll(args);
        // These local commands don't return machine-readable output. Keep their first
        // diagnostic on failure, but never mix remote stderr with a client response.
        boolean diagnostics = auth == null && !optional
                && Set.of("add", "commit", "checkout", "merge", "branch").contains(args.get(0));
        ProcessBuilder pb = new ProcessBuilder(command);
        if (diagnostics) pb.redirectErrorStream(true);
        else pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        if (p != null) pb.directory(p.toFile());
        var env = pb.environment();
        env.keySet().removeAll(List.of("GIT_DIR", "GIT_INDEX_FILE", "GIT_COMMON_DIR",
                "GIT_WORK_TREE", "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES"));
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("LC_ALL", "C");
        Path helper = null, identity = null;
        Process child = null;
        try {
            if (auth != null && auth.hasSshKey()) {
                identity = temp("rw-------");
                Files.writeString(identity, auth.sshPrivateKeyPem());
                String hosts = auth.knownHostsPath().toAbsolutePath().toString()
                        .replace("\\", "\\\\").replace("\"", "\\\"");
                env.put("GIT_SSH_COMMAND", "ssh -F /dev/null -i " + quote(identity.toString())
                        + " -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes"
                        + " -o PreferredAuthentications=publickey -o "
                        + quote("UserKnownHostsFile=\"" + hosts + "\""));
                if (auth.sshPassphrase() != null && !auth.sshPassphrase().isEmpty()) {
                    helper = temp("rwx------");
                    Files.writeString(helper, "#!/bin/sh\nprintf '%s\\n' \"$STUDIO_SSH_PASSWORD\"\n");
                    env.put("SSH_ASKPASS", helper.toString());
                    env.put("SSH_ASKPASS_REQUIRE", "force");
                    env.put("DISPLAY", ":0");
                    env.put("STUDIO_SSH_PASSWORD", auth.sshPassphrase());
                }
            } else if (auth != null && auth.hasCredentials()) {
                helper = temp("rwx------");
                Files.writeString(
                        helper,
                        "#!/bin/sh\n"
                            + "case \"$1\" in *Username*) printf '%s\\n"
                            + "' \"$STUDIO_USER\";; *) printf '%s\\n"
                            + "' \"$STUDIO_TOKEN\";; esac\n");
                env.put("GIT_ASKPASS", helper.toString());
                env.put("STUDIO_USER", or(auth.username(), "git"));
                env.put("STUDIO_TOKEN", auth.token());
            }
            child = pb.start();
            child.getOutputStream().close();
            var stream = child.getInputStream();
            FutureTask<byte[]> reader =
                    new FutureTask<>(
                            () -> {
                                try (stream) {
                                    byte[] data = stream.readNBytes(limit);
                                    stream.transferTo(OutputStream.nullOutputStream());
                                    return data;
                                }
                            });
            Thread thread = new Thread(reader, "git-studio-output");
            thread.setDaemon(true);
            thread.start();
            if (!child.waitFor(seconds, TimeUnit.SECONDS)) throw new IOException("Git timed out");
            byte[] data = reader.get(2, TimeUnit.SECONDS);
            if (child.exitValue() != 0) {
                if (optional) return new byte[0];
                if (diagnostics) {
                    var lines = new String(data, UTF_8).lines().toList();
                    for (String line : lines)
                        if (line.startsWith("fatal: ") || line.startsWith("error: ")
                                || line.startsWith("CONFLICT ") || line.startsWith("nothing to commit"))
                            throw new IOException(line);
                }
                throw new IOException(
                        "Git " + args.get(0) + " failed (exit " + child.exitValue() + ")");
            }
            if (data.length == limit && limit > DiffBuilder.LIMIT + 1)
                throw new IOException("Git response too large");
            return data;
        } finally {
            if (child != null && child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
            try {
                if (identity != null) Files.deleteIfExists(identity);
            } finally {
                if (helper != null) Files.deleteIfExists(helper);
            }
        }
    }

    private String git(Path p, String... args) throws Exception {
        return new String(run(p, 30, null, false, 32 * 1024 * 1024, List.of(args)), UTF_8);
    }

    private String optional(Path p, String... args) throws Exception {
        return new String(run(p, 30, null, true, 1024 * 1024, List.of(args)), UTF_8).strip();
    }

    private String head(Path p) throws Exception {
        return or(optional(p, "rev-parse", "--verify", "HEAD"), null);
    }

    private String branch(Path p) throws Exception {
        return or(optional(p, "symbolic-ref", "-q", "--short", "HEAD"), null);
    }

    public boolean isRepository(Path p) {
        return Files.isRegularFile(p.resolve(".git/HEAD"));
    }

    public void initRepo(Path p, String initial) throws Exception {
        Files.createDirectories(p);
        git(p, "init", "-b", ref(or(initial, "main")));
        if (optional(p, "config", "user.name").isEmpty())
            git(p, "config", "user.name", "Git Studio");
        if (optional(p, "config", "user.email").isEmpty())
            git(p, "config", "user.email", "git-studio@localhost");
    }

    private String state(char code) {
        return switch (code) {
            case 'A', 'C' -> "ADDED";
            case 'D' -> "DELETED";
            case 'R' -> "RENAMED";
            case '?' -> "UNTRACKED";
            case 'U' -> "CONFLICT";
            default -> "MODIFIED";
        };
    }

    public StatusResponse getStatus(Path p, String id, boolean hide, boolean protect, int count)
            throws Exception {
        List<FileChange> files = new ArrayList<>();
        String branch = null, head = null, upstream = null;
        int ahead = 0, behind = 0;
        if (isRepository(p)) {
            String[] rows = git(p, "status", "--porcelain=v2", "-b", "-uall", "-z").split("\0");
            for (int i = 0; i < rows.length; i++) {
                String row = rows[i];
                if (row.startsWith("# branch.")) {
                    String[] fields = row.split(" ");
                    switch (fields[1]) {
                        case "branch.oid" ->
                                head = fields[2].equals("(initial)") ? null : fields[2];
                        case "branch.head" ->
                                branch = fields[2].equals("(detached)") ? null : fields[2];
                        case "branch.upstream" -> upstream = fields[2];
                        case "branch.ab" -> {
                            ahead = Integer.parseInt(fields[2]);
                            behind = -Integer.parseInt(fields[3]);
                        }
                    }
                } else if (row.startsWith("? "))
                    files.add(change(row.substring(2), null, "UNTRACKED", false));
                else if (row.startsWith("u "))
                    files.add(change(row.split(" ", 11)[10], null, "CONFLICT", false));
                else if (row.startsWith("1 ") || row.startsWith("2 ")) {
                    int n = row.startsWith("2 ") ? 10 : 9;
                    var fields = row.split(" ", n);
                    String old = n == 10 ? rows[++i] : null;
                    for (int k = 0; k < 2; k++) {
                        char code = fields[1].charAt(k);
                        if (code != '.') files.add(change(fields[n - 1], old, state(code), k == 0));
                    }
                }
            }
        }
        return status(p, id, hide, protect, count, branch, head, upstream, ahead, behind, files);
    }

    private static final String FORMAT = "--format=%H%x00%P%x00%an%x00%ae%x00%at%x00%s%x00%B%x00%D";

    private List<CommitInfo> log(Path p, String revision, int limit, String search)
            throws Exception {
        List<String> args =
                new ArrayList<>(List.of("log", "--topo-order", "--decorate=full", "-z", FORMAT));
        if (search == null || search.isBlank()) args.add("--max-count=" + limit);
        args.add(revision);
        args.add("--");
        String[] data = git(p, args.toArray(String[]::new)).split("\0", -1);
        List<CommitInfo> result = new ArrayList<>();
        for (int i = 0; i + 7 < data.length && result.size() < limit; i += 8) {
            var badges = new ArrayList<RefBadge>();
            for (String raw : data[i + 7].split(", ")) {
                String r = raw.replaceFirst("^(HEAD -> |tag: )", "");
                if (r.startsWith("refs/heads/")
                        || r.startsWith("refs/tags/")
                        || r.startsWith("refs/remotes/")) badges.add(badge(r));
            }
            var c =
                    new CommitInfo(
                            data[i],
                            shortId(data[i]),
                            data[i + 1].isEmpty() ? List.of() : List.of(data[i + 1].split(" ")),
                            data[i + 2],
                            data[i + 3],
                            Long.parseLong(data[i + 4]),
                            data[i + 5],
                            data[i + 6],
                            badges);
            if (matches(c, search)) result.add(c);
        }
        return result;
    }

    public GraphResponse getGraph(Path p, String id, int limit, String filter, String search)
            throws Exception {
        if (!isRepository(p)) return graph(id, null, null, List.of(), List.of());
        return graph(
                id,
                head(p),
                branch(p),
                log(p, filter == null || filter.isBlank() ? "--all" : ref(filter), limit, search),
                listWorktrees(p));
    }

    public CommitDetailResponse getCommitDetail(Path p, String id, String sha) throws Exception {
        var c = log(p, ref(sha), 1, null).get(0);
        String parent = c.parentShas().isEmpty() ? null : c.parentShas().get(0);
        var args =
                new ArrayList<>(
                        List.of(
                                "diff-tree",
                                "--root",
                                "--no-commit-id",
                                "-r",
                                "--no-renames",
                                "-z",
                                "--name-status"));
        if (parent != null) args.add(parent);
        args.add(c.sha());
        var rows = git(p, args.toArray(String[]::new)).split("\0");
        List<FileChange> changes = new ArrayList<>();
        for (int i = 0; i + 1 < rows.length; i += 2)
            changes.add(change(rows[i + 1], null, state(rows[i].charAt(0)), false));
        args.set(6, "--numstat");
        int adds = 0, deletes = 0;
        for (var row : git(p, args.toArray(String[]::new)).split("\0")) {
            var f = row.split("\t", 3);
            if (f.length == 3 && !f[0].equals("-")) {
                adds += Integer.parseInt(f[0]);
                deletes += Integer.parseInt(f[1]);
            }
        }
        var files = IgnitionResourceClassifier.classifyAndGroup(changes, false);
        return new CommitDetailResponse(id, c, files.files(), files.groups(), adds, deletes);
    }

    public List<BranchInfo> getBranches(Path p) throws Exception {
        if (!isRepository(p)) return List.of();
        var trees = listWorktrees(p);
        var out = new ArrayList<BranchInfo>();
        for (var row :
                git(
                                p,
                                "for-each-ref",
                                "--format=%(refname)%00%(objectname)%00%(HEAD)%00%(upstream:short)%00%(committerdate:unix)%00%(subject)",
                                "refs/heads",
                                "refs/remotes")
                        .lines()
                        .toList()) {
            var f = row.split("\0", -1);
            boolean remote = f[0].startsWith("refs/remotes/");
            String name = badge(f[0]).name();
            int ahead = 0, behind = 0;
            if (!f[3].isBlank()) {
                var counts =
                        optional(p, "rev-list", "--left-right", "--count", f[0] + "..." + f[3])
                                .split("\\s+");
                if (counts.length == 2) {
                    ahead = Integer.parseInt(counts[0]);
                    behind = Integer.parseInt(counts[1]);
                }
            }
            out.add(
                    new BranchInfo(
                            name,
                            f[0],
                            f[1],
                            shortId(f[1]),
                            remote,
                            f[2].equals("*"),
                            or(f[3], null),
                            ahead,
                            behind,
                            f[5],
                            Long.parseLong(f[4]),
                            remote ? null : worktreeFor(trees, name)));
        }
        return out;
    }

    public void createBranch(Path p, String name, String start, boolean checkout) throws Exception {
        if (checkout) git(p, "checkout", "-b", ref(name), ref(or(start, "HEAD")));
        else git(p, "branch", ref(name), ref(or(start, "HEAD")));
    }

    public void checkoutBranch(Path p, String target) throws Exception {
        git(p, "checkout", ref(target), "--");
    }

    public void deleteBranch(Path p, String name, boolean force) throws Exception {
        git(p, "branch", force ? "-D" : "-d", ref(name));
    }

    public String mergeBranch(Path p, String name) throws Exception {
        try {
            git(p, "merge", "--no-edit", ref(name));
        } catch (IOException failure) {
            if (Files.exists(p.resolve(".git/MERGE_HEAD"))) {
                var paths = MergeConflicts.paths(p);
                if (!paths.isEmpty()) throw new MergeConflictException(paths);
            }
            throw failure;
        }
        return head(p);
    }

    public void abortMerge(Path p) throws Exception {
        git(p, "merge", "--abort");
    }

    @Override
    public void resetHard(Path p, String sha) throws Exception {
        git(p, "reset", "--hard", ref(sha));
    }

    private void paths(Path p, List<String> paths, String... cmd) throws Exception {
        if (paths.isEmpty()) return;
        List<String> args = new ArrayList<>(List.of(cmd));
        args.add("--");
        for (var path : paths) {
            safe(p, path);
            args.add(path);
        }
        git(p, args.toArray(String[]::new));
    }

    public void stage(Path p, List<String> paths) throws Exception {
        paths(p, paths, "add", "-A");
    }

    public void unstage(Path p, List<String> paths) throws Exception {
        paths(p, paths, "reset", "-q");
    }

    public void discard(Path p, List<String> paths) throws Exception {
        for (var path : paths) {
            Path file = safe(p, path);
            if (optional(p, "ls-files", "--", path).isEmpty()) {
                if (Files.isRegularFile(file)) Files.delete(file);
            } else git(p, "restore", "--worktree", "--", path);
        }
    }

    public String commit(Path p, String message, boolean amend, String name, String email)
            throws Exception {
        var args = new ArrayList<>(List.of("commit", "-m", required(message)));
        if (amend) args.add("--amend");
        if (name != null || email != null)
            args.add(
                    "--author="
                            + or(name, "Git Studio")
                            + " <"
                            + or(email, "git-studio@localhost")
                            + ">");
        git(p, args.toArray(String[]::new));
        return head(p);
    }

    public String cherryPick(Path p, String sha) throws Exception {
        git(p, "cherry-pick", ref(sha));
        return head(p);
    }

    public String revertCommit(Path p, String sha) throws Exception {
        git(p, "revert", "--no-edit", ref(sha));
        return head(p);
    }

    public void createTag(Path p, String name, String target, String msg) throws Exception {
        if (msg == null || msg.isBlank()) git(p, "tag", ref(name), ref(or(target, "HEAD")));
        else git(p, "tag", "-a", ref(name), ref(or(target, "HEAD")), "-m", msg);
    }

    private byte[] show(Path p, String rev, String path) throws Exception {
        return run(p, 30, null, true, DiffBuilder.LIMIT + 1, List.of("show", rev + ":" + path));
    }

    public DiffResponse getDiff(
            Path p, String id, String path, boolean staged, String sha, Path tree)
            throws Exception {
        if (tree != null) return diffWorktreeResource(p, id, tree, path);
        Path file = safe(p, path);
        if (sha != null && !sha.isBlank()) {
            String commit = git(p, "rev-parse", "--verify", ref(sha) + "^{commit}").strip();
            return DiffBuilder.build(
                    id, path, sha + "^", sha, show(p, commit + "^", path), show(p, commit, path));
        }
        var index = show(p, "", path);
        return staged
                ? DiffBuilder.build(id, path, "HEAD", "Index", show(p, "HEAD", path), index)
                : DiffBuilder.build(
                        id, path, "Index", "Working tree", index, DiffBuilder.read(file));
    }

    @Override
    public String commitInWorktree(Path repo, Path tree, String message, String name, String email)
            throws Exception {
        required(message);
        PureJavaWorktreeManager.linked(repo, tree);
        String target = optional(tree, "symbolic-ref", "-q", "HEAD");
        if (!target.isEmpty() && (!target.startsWith("refs/heads/")
                || target.equals(optional(repo, "symbolic-ref", "-q", "HEAD"))))
            throw new IllegalArgumentException("Invalid worktree branch");
        git(tree, "add", "-A");
        return commit(tree, message, false, name, email);
    }

    @Override
    public List<String> listWorktreeDirtyPaths(Path repo, Path tree) throws Exception {
        PureJavaWorktreeManager.linked(repo, tree);
        return Arrays.stream(git(tree, "status", "--porcelain", "-uall", "-z", "--no-renames")
                        .split("\0"))
                .filter(row -> !row.isEmpty())
                .map(row -> row.substring(3))
                .sorted()
                .toList();
    }

    @Override
    public void restoreFileFromCommit(Path repo, String sha, String path) throws Exception {
        git(repo, "checkout", PureJavaWorktreeManager.restoreSource(repo, sha, path), "--", path);
    }

    public List<WorktreeInfo> listWorktrees(Path p) throws Exception {
        if (!isRepository(p)) return List.of();
        List<WorktreeInfo> out = new ArrayList<>();
        for (String part : git(p, "worktree", "list", "--porcelain", "-z").split("\0\0")) {
            Map<String, String> values = new HashMap<>();
            for (String row : part.split("\0")) {
                var pair = row.split(" ", 2);
                values.put(pair[0], pair.length == 1 ? "" : pair[1]);
            }
            Path root = Path.of(values.get("worktree"));
            String sha = values.get("HEAD");
            if ("0".repeat(40).equals(sha)) sha = null;
            boolean main = out.isEmpty();
            var branch = values.get("branch");
            int dirty = 0;
            if (Files.isDirectory(root) && !values.containsKey("prunable")) {
                if (!main) PureJavaWorktreeManager.linked(p, root);
                String status = git(root, "status", "--porcelain", "-uall", "-z", "--no-renames");
                if (!status.isEmpty()) dirty = status.split("\0").length;
            }
            out.add(
                    new WorktreeInfo(
                            root.getFileName().toString(),
                            root.toString(),
                            branch == null ? null : badge(branch).name(),
                            sha,
                            shortId(sha),
                            main,
                            values.containsKey("detached"),
                            values.containsKey("locked"),
                            values.get("locked"),
                            values.containsKey("prunable"),
                            dirty));
        }
        return out;
    }

    public WorktreeInfo addWorktree(
            Path p, Path base, String name, String branch, String start, boolean create)
            throws Exception {
        var root = destination(p, base, name);
        if (create)
            git(
                    p,
                    "worktree",
                    "add",
                    "-b",
                    ref(or(branch, name)),
                    root.toString(),
                    ref(or(start, "HEAD")));
        else if (branch == null || branch.isBlank())
            git(p, "worktree", "add", "--detach", root.toString(), ref(or(start, "HEAD")));
        else git(p, "worktree", "add", root.toString(), ref(branch));
        return listWorktrees(p).stream()
                .filter(t -> t.path().equals(root.toString()))
                .findFirst()
                .orElseThrow();
    }

    public void removeWorktree(Path p, Path t, boolean force) throws Exception {
        PureJavaWorktreeManager.linked(p, t);
        if (force) git(p, "worktree", "remove", "--force", "--force", t.toString());
        else git(p, "worktree", "remove", t.toString());
    }

    public void lockWorktree(Path p, Path t, String reason) throws Exception {
        PureJavaWorktreeManager.linked(p, t);
        git(p, "worktree", "lock", "--reason", or(reason, ""), t.toString());
    }

    public void unlockWorktree(Path p, Path t) throws Exception {
        PureJavaWorktreeManager.linked(p, t);
        git(p, "worktree", "unlock", t.toString());
    }

    public int pruneWorktrees(Path p) throws Exception {
        int n = listWorktrees(p).size();
        git(p, "worktree", "prune", "--expire", "now");
        return n - listWorktrees(p).size();
    }

    public List<WorktreeResourceInfo> listWorktreeResources(Path p, Path t) throws Exception {
        return trees.listWorktreeResources(p, t);
    }

    public DiffResponse diffWorktreeResource(Path p, String id, Path t, String file)
            throws Exception {
        return trees.diffWorktreeResource(p, id, t, file);
    }

    public List<StashEntry> listStashes(Path p) throws Exception {
        var out = new ArrayList<StashEntry>();
        for (var row :
                git(p, "stash", "list", "--format=%gd%x00%H%x00%s%x00%ct").lines().toList()) {
            var f = row.split("\0");
            out.add(new StashEntry(out.size(), f[0], f[1], f[2], Long.parseLong(f[3])));
        }
        return out;
    }

    public void pushStash(Path p, String msg, boolean include) throws Exception {
        git(
                p,
                "stash",
                "push",
                include ? "--include-untracked" : "--no-include-untracked",
                "-m",
                or(msg, "Git Studio"));
    }

    public void popStash(Path p, int index) throws Exception {
        git(p, "stash", "pop", "stash@{" + index + "}");
    }

    public void dropStash(Path p, int index) throws Exception {
        git(p, "stash", "drop", "stash@{" + index + "}");
    }

    public List<RemoteInfo> listRemotes(Path p) throws Exception {
        var result = new ArrayList<RemoteInfo>();
        for (String name : git(p, "remote").lines().toList())
            result.add(
                    new RemoteInfo(
                            name,
                            cleanUrl(git(p, "remote", "get-url", ref(name)).trim()),
                            cleanUrl(git(p, "remote", "get-url", "--push", name).trim()),
                            false,
                            null));
        return result;
    }

    public void addRemote(Path p, String name, String url) throws Exception {
        git(p, "remote", "add", ref(name), url(url));
    }

    public void removeRemote(Path p, String name) throws Exception {
        git(p, "remote", "remove", ref(name));
    }

    public String fetch(Path p, String remote, RemoteAuth auth) throws Exception {
        run(p, 120, auth, false, 1048576, List.of("fetch", ref(remote)));
        return "Fetched";
    }

    public String pull(Path p, String remote, String branch, RemoteAuth auth) throws Exception {
        run(
                p,
                120,
                auth,
                false,
                1048576,
                List.of(
                        "pull",
                        "--no-rebase",
                        "--no-edit",
                        ref(remote),
                        ref(or(branch, branch(p)))));
        return "Pulled";
    }

    public String push(
            Path p, String remote, String branch, boolean upstream, boolean force, RemoteAuth auth)
            throws Exception {
        var args = new ArrayList<>(List.of("push"));
        if (upstream) args.add("--set-upstream");
        if (force) args.add("--force-with-lease");
        args.add(ref(remote));
        args.add(ref(or(branch, branch(p))));
        run(p, 120, auth, false, 1048576, args);
        return "Pushed";
    }
}
