package io.rungsmith.ignition.gitstudio.gateway.service;

import static io.rungsmith.ignition.gitstudio.common.Constants.*;
import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;

import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.common.model.ApplicationScope;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.ignition.SemanticIgnitionDiff;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public final class GitStudioService {
    public record CallerContext(String actor, String actorHost, int scope, boolean apiTokenAuth) {}

    private static final CallerContext SYSTEM =
            new CallerContext("system", "", ApplicationScope.GATEWAY, false);

    public static final Set<String> READ_ACTIONS = Set.of(
            "overview", "status", "graph", "commit.detail", "branches", "worktrees",
            "worktree.resources", "diff", "stashes", "remotes", "conflicts.list", "ssh.list",
            "diff.semantic", "pr.link", "agent.manifest", "agent.worktrees", "agent.listFiles",
            "agent.readFile");
    public static final Set<String> WRITE_ACTIONS = Set.of(
            "repo.init", "stage", "unstage", "discard", "commit", "branch.create", "branch.checkout",
            "branch.delete", "branch.merge", "commit.cherryPick", "commit.revert", "commit.restoreFile",
            "tag.create", "worktree.add", "worktree.remove", "worktree.lock", "worktree.unlock",
            "worktree.prune", "worktree.importResource", "stash.push", "stash.pop", "stash.drop",
            "remote.add", "remote.remove", "remote.fetch", "remote.pull", "remote.push", "rescan",
            "conflicts.resolve", "conflicts.complete", "conflicts.abort", "ssh.generate", "ssh.import",
            "ssh.delete", "agent.claim", "agent.status", "agent.commit", "agent.promote",
            "agent.writeFile", "agent.deleteFile");

    public static final Map<String, String> AGENT_ROUTES = Map.of(
            "agent.manifest", "/api/agent/manifest",
            "agent.worktrees", "/api/agent/worktrees",
            "agent.claim", "/api/agent/worktree/claim",
            "agent.listFiles", "/api/agent/worktree/files",
            "agent.readFile", "/api/agent/worktree/file",
            "agent.writeFile", "/api/agent/worktree/file",
            "agent.deleteFile", "/api/agent/worktree/delete-file",
            "agent.status", "/api/agent/worktree/status",
            "agent.commit", "/api/agent/worktree/commit",
            "agent.promote", "/api/agent/worktree/promote");
    private final PureJavaWorktreeManager trees = new PureJavaWorktreeManager();
    private final Path data, base;
    private final GitEngine e;
    private final CredentialStore store;
    private final IgnitionSafetyGuard guard;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public GitStudioService(
            Path data, GitEngine e, CredentialStore store, IgnitionSafetyGuard guard) {
        this.data = data.toAbsolutePath().normalize();
        base = this.data.resolve(WORKTREES_DIR_NAME);
        this.e = e;
        this.store = store;
        this.guard = guard;
    }

    private record Args(JsonObject j) {
        String s(String... keys) {
            for (String k : keys)
                if (j.has(k) && !j.get(k).isJsonNull() && !j.get(k).getAsString().isBlank())
                    return j.get(k).getAsString();
            return null;
        }

        String raw(String key) {
            return j.has(key) && !j.get(key).isJsonNull() ? j.get(key).getAsString() : null;
        }

        boolean b(String... keys) {
            return Arrays.stream(keys).anyMatch(k -> Boolean.parseBoolean(s(k)));
        }

        int n(String key, int fallback) {
            return s(key) == null ? fallback : Integer.parseInt(s(key));
        }
    }

    private Map<String, Path> repos() throws Exception {
        Map<String, Path> out = new LinkedHashMap<>();
        out.put(GATEWAY_DATA_REPO_ID, data);
        Path projects = safe(data, "projects");
        if (Files.isDirectory(projects))
            try (var list = Files.list(projects)) {
                list.sorted()
                        .filter(
                                p ->
                                        Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                                                && !p.getFileName().toString().startsWith("."))
                        .forEach(p -> out.put(PROJECT_REPO_PREFIX + p.getFileName(), p));
            }
        return out;
    }

    public OverviewResponse overview() throws Exception {
        List<RepoSummary> out = new ArrayList<>();
        var sessions = guard.activeDesigners();
        for (var r : repos().entrySet()) {
            var id = r.getKey();
            var p = r.getValue();
            var lock = locks.computeIfAbsent(id, k -> new ReentrantLock());
            lock.lock();
            try {
                validate(p);
                var s = e.getStatus(p, id, false, guard.protectedMode(), sessions.size());
                int staged = 0, untracked = 0;
                for (var f : s.files())
                    if (f.staged()) staged++;
                    else if (f.status().equals("UNTRACKED")) untracked++;
                boolean sensitive = false;
                if (s.initialized())
                    try (var g = org.eclipse.jgit.api.Git.open(p.toFile())) {
                        var index = g.getRepository().readDirCache();
                        for (int i = 0; i < index.getEntryCount(); i++)
                            if (IgnitionResourceClassifier.sensitiveReason(
                                            index.getEntry(i).getPathString())
                                    != null) {
                                sensitive = true;
                                break;
                            }
                    }
                out.add(
                        new RepoSummary(
                                id,
                                p.equals(data) ? "Gateway Data" : p.getFileName().toString(),
                                p.equals(data) ? "GATEWAY_DATA" : "PROJECT",
                                p.toString(),
                                s.initialized(),
                                s.branch(),
                                s.headSha(),
                                s.detachedHead(),
                                staged,
                                s.files().size() - staged - untracked,
                                untracked,
                                s.ahead(),
                                s.behind(),
                                Math.max(0, e.listWorktrees(p).size() - 1),
                                s.hasGitignore(),
                                sensitive));
            } finally {
                lock.unlock();
            }
        }
        return new OverviewResponse(
                guard.gatewayName(),
                guard.version(),
                guard.activeMode(),
                guard.protectedMode(),
                e.getCapabilities(),
                out,
                sessions,
                base.toString());
    }

    private void validate(Path p) {
        Path git = p.resolve(".git");
        if (Files.exists(git, LinkOption.NOFOLLOW_LINKS)
                && !Files.isDirectory(git, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Invalid repository");
    }

    public static ActionResponse error(String message) {
        return new ActionResponse(false, message, "ERROR", null, false, List.of(), List.of());
    }

    public static String safeMessage(Exception ex) {
        if (ex instanceof JsonParseException) return "Invalid JSON request";
        String message = Objects.toString(ex.getMessage(), "").strip().lines()
                .findFirst().orElse(ex.getClass().getSimpleName());
        if (message.matches("(?i).*(://|authorization|password|token|secret|bearer |api[-_ ]?key|gh[pousr]_|github_pat_).*"))
            return "Git operation failed (sensitive details omitted)";
        return message.substring(0, Math.min(240, message.length()));
    }

    public String dispatch(String action, String json) {
        return dispatch(action, json, SYSTEM);
    }

    public String dispatch(String action, String json, CallerContext caller) {
        try {
            return GitJson.toJson(execute(action, GitJson.fromJson(json, JsonObject.class), caller));
        } catch (Exception ex) {
            return GitJson.toJson(error(safeMessage(ex)));
        }
    }

    public Object execute(String action, JsonObject json) throws Exception {
        return execute(action, json, SYSTEM);
    }

    public Object execute(String action, JsonObject json, CallerContext caller) throws Exception {
        required(action);
        Args a = new Args(json == null ? new JsonObject() : json);
        if (!READ_ACTIONS.contains(action) && !WRITE_ACTIONS.contains(action))
            throw new IllegalArgumentException("Unknown action");
        // Audit only known repository IDs, registered actions and result codes. Request payloads
        // and exception messages may contain credentials, commit messages or file contents.
        boolean mutation = WRITE_ACTIONS.contains(action);
        String target = GATEWAY_DATA_REPO_ID;
        String code = "ERROR";
        boolean ok = false;
        try {
            Path repo = null;
            if (!action.startsWith("ssh.") && !action.equals("overview") && !action.equals("agent.manifest")) {
                String id = Objects.requireNonNullElse(a.s("repoId"), GATEWAY_DATA_REPO_ID);
                repo = repos().get(id);
                if (repo == null) throw new IllegalArgumentException("Unknown repository");
                target = id;
            }
            if (mutation && (!action.equals("branch.create") || a.b("checkout"))) {
                String denial = guard.checkLiveMutationPolicy(caller.actor(), caller.apiTokenAuth(), action);
                if (denial != null) {
                    code = "RBAC_DENIED";
                    return new ActionResponse(false, denial, code, null, false, List.of(), List.of());
                }
            }
            Object result = run(action, a, target, repo);
            if (result instanceof ActionResponse response) {
                code = response.code();
                ok = response.ok();
            } else {
                code = "OK";
                ok = true;
            }
            return result;
        } finally {
            if (mutation) guard.recordAudit(caller.actor(), caller.actorHost(), caller.scope(), action,
                    target, code, ok, "RBAC_DENIED".equals(code));
        }
    }

    private Object run(String action, Args a, String id, Path p) throws Exception {
        if (action.startsWith("ssh.")) {
            return switch (action) {
                case "ssh.list" -> store.listSshKeys();
                case "ssh.generate" -> store.generateSshKey(required(a.s("label")), a.raw("passphrase"));
                case "ssh.import" -> store.importSshKey(required(a.s("label")),
                        required(a.s("privateKey")), a.raw("passphrase"));
                case "ssh.delete" -> {
                    store.deleteSshKey(required(a.s("id")));
                    yield new ActionResponse(true, "SSH key deleted", "OK", null, false, List.of(), List.of());
                }
                default -> throw new IllegalArgumentException("Unknown action");
            };
        }
        if ("overview".equals(action)) return overview();
        if ("agent.manifest".equals(action)) {
            var ids = repos().entrySet().stream().filter(r -> e.isRepository(r.getValue()))
                    .map(Map.Entry::getKey).toList();
            return new AgentManifestResponse("0.4.0", API_BASE_PATH, "X-Ignition-API-Token",
                    base.toString(), ids, AGENT_ROUTES.values().stream().sorted().toList(),
                    "Send your API token on each request. POST claim with repoId, agentName and task. "
                    + "Use GET files and GET/POST file under agent/worktree with worktreePath. POST commit with "
                    + "worktreePath, message and markReady=true. Review GET worktrees and GET diff "
                    + "before POST promote with mode=merge. Include repoId throughout.");
        }
        var lock = locks.computeIfAbsent(id, k -> new ReentrantLock());
        lock.lock();
        try {
            validate(p);
            return perform(action, id, p, a);
        } catch (MergeConflictException ex) {
            var paths = ex.conflictedPaths();
            return new ActionResponse(false, ex.getMessage(), "MERGE_CONFLICT",
                    String.join(", ", paths), false, List.of(), paths);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            return error(action.startsWith("remote.") ? "Remote operation failed" : safeMessage(ex));
        } finally {
            lock.unlock();
        }
    }

    private WorktreeInfo worktree(Path p, Args a) throws Exception {
        Path t = Path.of(required(a.s("worktreePath", "path")));
        if (!t.isAbsolute()
                || !t.equals(t.normalize())
                || !t.startsWith(base)
                || t.getNameCount() != base.getNameCount() + 2
                || !Files.isDirectory(t, LinkOption.NOFOLLOW_LINKS)
                || !t.toRealPath().equals(t))
            throw new IllegalArgumentException("Invalid worktree");
        return e.listWorktrees(p).stream()
                .filter(w -> !w.main() && !w.prunable() && w.path().equals(t.toString()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Invalid worktree"));
    }

    private Path tree(Path p, Args a) throws Exception {
        return Path.of(worktree(p, a).path());
    }

    private Path file(Path root, String path) {
        Path f = safe(root, path);
        if (reserved(path)
                || f.startsWith(base) && !root.startsWith(base))
            throw new IllegalArgumentException("Reserved path");
        return f;
    }

    private void copy(Path p, Path t, String rel) throws Exception {
        Path src = file(t, rel);
        file(p, rel);
        if (!Files.exists(src)) throw new IllegalArgumentException("Missing resource");
        try (var walk = Files.walk(src)) {
            var files = walk.toList();
            for (Path x : files) {
                String path = t.relativize(x).toString();
                file(t, path);
                file(p, path);
                if (IgnitionResourceClassifier.sensitiveReason(path) != null
                        || !Files.isDirectory(x) && !Files.isRegularFile(x))
                    throw new IllegalArgumentException("Unsafe resource");
            }
            for (Path x : files)
                if (Files.isRegularFile(x)) {
                    Path dst = file(p, t.relativize(x).toString());
                    Files.createDirectories(dst.getParent());
                    Files.copy(x, dst, StandardCopyOption.REPLACE_EXISTING);
                }
        }
    }

    private static String slug(String text, String fallback) {
        String result = Objects.toString(text, "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return result.isEmpty() ? fallback : result;
    }

    private static long now() {
        return java.time.Instant.now().getEpochSecond();
    }

    private AgentWorktreeMeta metadata(Path p, Path t, String branch) throws Exception {
        var meta = t == null ? null : trees.readAgentMeta(p, t);
        if (meta != null) return meta;
        if (branch == null) branch = e.getStatus(p, "", false, false, 0).branch();
        return new AgentWorktreeMeta("human", "", "WORKING", 0, 0,
                Objects.requireNonNullElse(branch, "main"), null);
    }

    private AgentWorktreeInfo agentInfo(Path p, WorktreeInfo wt, StatusResponse live)
            throws Exception {
        Path t = wt.prunable() ? null : Path.of(wt.path());
        var meta = metadata(p, t, live.branch());
        String branch = meta.baseBranch();
        if (branch == null || branch.isBlank())
            branch = Objects.requireNonNullElse(live.branch(), "main");
        var changed = t == null ? List.<WorktreeResourceInfo>of()
                : e.listWorktreeResources(p, t).stream()
                        .filter(r -> !"SAME".equals(r.liveComparison())).toList();
        boolean conflicts = changed.stream().anyMatch(r -> live.files().stream().anyMatch(f ->
                overlaps(r.relativePath(), f.path()) || overlaps(r.relativePath(), f.oldPath())));
        return new AgentWorktreeInfo(wt, meta, trees.aheadOfBase(p, wt, branch), changed, conflicts);
    }

    private static boolean overlaps(String resource, String file) {
        return file != null && (file.equals(resource) || file.startsWith(resource + "/"));
    }

    private AgentClaimResponse claim(Path p, String id, Args a) throws Exception {
        var live = e.getStatus(p, id, false, false, 0);
        String agent = slug(a.s("agentName"), "agent");
        String task = Objects.requireNonNullElse(a.s("task"), "task");
        String topic = slug(task, "task");
        if (topic.length() > 100) topic = topic.substring(0, 100);
        String start = Objects.requireNonNullElse(a.s("baseRef"),
                Objects.requireNonNullElse(live.branch(), "HEAD"));
        String name = a.s("name"), branch = a.s("branch");
        var names = new HashSet<String>();
        for (var wt : e.listWorktrees(p)) if (!wt.main()) names.add(wt.name());
        Path directory = worktreeDirectory(p, base);
        var branches = new HashSet<String>();
        for (var b : e.getBranches(p)) if (!b.remote()) branches.add(b.name());
        String defaultName = agent + "-" + topic, defaultBranch = "agent/" + agent + "/" + topic;
        String suffix = "";
        int n = 2;
        while ((name == null && (names.contains(defaultName + suffix)
                        || Files.exists(directory.resolve(defaultName + suffix), LinkOption.NOFOLLOW_LINKS)))
                || (branch == null && branches.contains(defaultBranch + suffix))) {
            suffix = "-" + n++;
        }
        var wt = e.addWorktree(p, base, Objects.requireNonNullElse(name, defaultName + suffix),
                Objects.requireNonNullElse(branch, defaultBranch + suffix), start, true);
        long now = now();
        trees.writeAgentMeta(p, Path.of(wt.path()),
                new AgentWorktreeMeta(agent, task, "WORKING", now, now, start, null));
        guard.notifyDesigners();
        return new AgentClaimResponse(true, "Worktree claimed", "OK", agentInfo(p, wt, live));
    }

    private void updateStatus(Path p, Path t, AgentWorktreeMeta meta, String status, String note)
            throws Exception {
        if (!Set.of("WORKING", "READY", "MERGED", "ABANDONED").contains(status))
            throw new IllegalArgumentException("Invalid worktree status");
        trees.writeAgentMeta(p, t, new AgentWorktreeMeta(meta.agentName(), meta.task(), status,
                meta.createdEpochSeconds(), now(), meta.baseBranch(),
                note == null ? meta.note() : note));
    }

    private ActionResponse commitAgent(Path p, Args a) throws Exception {
        Path t = tree(p, a);
        var blocked = e.listWorktreeDirtyPaths(p, t).stream()
                .filter(x -> IgnitionResourceClassifier.sensitiveReason(x) != null
                        || Path.of(x).getFileName().toString().startsWith("git-studio-credentials"))
                .toList();
        if (!blocked.isEmpty() && !a.b("forceSensitive", "force"))
            return new ActionResponse(false, "Sensitive files", "WARNING_SENSITIVE",
                    null, false, List.of(), blocked);
        var meta = trees.readAgentMeta(p, t);
        String agent = meta == null ? "AI Agent" : Objects.requireNonNullElse(meta.agentName(), "AI Agent");
        String sha = e.commitInWorktree(p, t, required(a.s("message")),
                Objects.requireNonNullElse(a.s("authorName"), agent),
                Objects.requireNonNullElse(a.s("authorEmail"), slug(agent, "agent") + "@git-studio.local"));
        if (a.b("markReady"))
            updateStatus(p, t, meta == null ? metadata(p, t, null) : meta, "READY", null);
        guard.notifyDesigners();
        return new ActionResponse(true, "Committed in worktree", "OK", sha, false, List.of(), List.of());
    }

    private ActionResponse promote(Path p, String id, Args a) throws Exception {
        var wt = worktree(p, a);
        Path t = Path.of(wt.path());
        var meta = metadata(p, t, null);
        String mode = Objects.requireNonNullElse(a.s("mode"), "merge");
        boolean cleanup = a.b("cleanup") && !mode.equals("switch");
        if (cleanup && (wt.locked() || wt.dirtyCount() > 0))
            throw new IllegalStateException("Commit changes and unlock the worktree before cleanup");
        String message, detail = wt.headSha();
        switch (mode) {
            case "merge" -> {
                if (wt.detached()) throw new IllegalArgumentException("Merge requires a branch");
                detail = e.mergeBranch(p, "refs/heads/" + wt.branch());
                message = "Merged " + wt.branch();
            }
            case "import" -> {
                int count = 0;
                for (var r : e.listWorktreeResources(p, t)) {
                    if (Set.of("MODIFIED", "ONLY_IN_WORKTREE").contains(r.liveComparison())) {
                        copy(p, t, r.relativePath());
                        count++;
                    }
                }
                message = "Imported " + count + " resources";
            }
            case "switch" -> {
                if (!e.getStatus(p, id, false, false, 0).files().isEmpty())
                    throw new IllegalStateException("Commit or stash live changes before switching");
                e.checkoutBranch(p, required(wt.headSha()));
                message = "Checked out " + wt.headSha() + " on live (detached HEAD). Linked worktree retained.";
            }
            default -> throw new IllegalArgumentException("Invalid promotion mode");
        }
        try {
            updateStatus(p, t, meta, "MERGED", null);
            if (cleanup) e.removeWorktree(p, t, false);
        } finally {
            guard.rescan(id);
        }
        return new ActionResponse(true, message, "OK", detail, true, List.of(), List.of());
    }

    private Object perform(String action, String id, Path p, Args a) throws Exception {
        boolean force = a.b("force"), checkout = a.b("checkout");
        String name = a.s("name", "branch"),
                branch = a.s("branch", "name"),
                sha = a.s("sha", "commitSha", "target", "targetSha"),
                start = a.s("startPoint", "baseRef"),
                msg = a.s("message");
        String remote = Objects.requireNonNullElse(a.s("remote", "remoteName", "name"), "origin");
        boolean live =
                Set.of(
                                        "agent.promote",
                                        "commit.restoreFile",
                                        "discard",
                                        "branch.checkout",
                                        "branch.merge",
                                        "conflicts.complete",
                                        "conflicts.abort",
                                        "commit.cherryPick",
                                        "commit.revert",
                                        "worktree.importResource",
                                        "stash.pop",
                                        "stash.push",
                                        "remote.pull")
                                .contains(action)
                        || action.equals("branch.create") && checkout;
        if (live || action.equals("conflicts.resolve")) {
            if (guard.protectedMode())
                return new ActionResponse(
                        false,
                        "Protected deployment mode",
                        "PROTECTED_MODE",
                        null,
                        false,
                        List.of(),
                        List.of());
            var sessions = guard.activeDesigners();
            if (live && !sessions.isEmpty() && !force
                    && (action.equals("commit.restoreFile") || !a.b("forceActiveDesigners")))
                return new ActionResponse(
                        false,
                        "Designers connected",
                        "WARNING_DESIGNERS_CONNECTED",
                        null,
                        false,
                        sessions,
                        List.of());
        }
        if (!e.isRepository(p)
                && !Set.of("repo.init", "status", "graph", "branches", "worktrees", "agent.worktrees", "conflicts.list", "rescan")
                        .contains(action))
            throw new IllegalArgumentException("Initialize repository first");
        String detail = null;
        switch (action) {
            case "agent.worktrees": {
                var status = e.getStatus(p, id, false, false, 0);
                List<AgentWorktreeInfo> agents = new ArrayList<>();
                for (var wt : e.listWorktrees(p))
                    if (!wt.main()) agents.add(agentInfo(p, wt, status));
                return agents;
            }
            case "agent.listFiles":
                return WorktreeFiles.list(tree(p, a), a.s("prefix"));
            case "agent.readFile":
                return WorktreeFiles.read(tree(p, a), required(a.s("path")));
            case "agent.writeFile":
            case "agent.deleteFile": {
                Path root = tree(p, a);
                String path = required(a.s("path"));
                ActionResponse blocked = action.equals("agent.writeFile")
                        ? WorktreeFiles.write(root, path, a.raw("content"), a.b("allowInvalidJson"))
                        : WorktreeFiles.delete(root, path);
                if (blocked != null) return blocked;
                guard.notifyDesigners();
                break;
            }
            case "agent.claim":
                return claim(p, id, a);
            case "agent.status": {
                Path t = tree(p, a);
                updateStatus(p, t, metadata(p, t, null), required(a.s("status")), a.s("note"));
                guard.notifyDesigners();
                break;
            }
            case "agent.commit":
                return commitAgent(p, a);
            case "agent.promote":
                return promote(p, id, a);
            case "commit.restoreFile": {
                String path = required(a.s("path"));
                file(p, path);
                if (IgnitionResourceClassifier.sensitiveReason(path) != null)
                    throw new IllegalArgumentException("Cannot restore sensitive files");
                e.restoreFileFromCommit(p, required(sha), path);
                break;
            }
            case "status":
                return e.getStatus(
                        p,
                        id,
                        a.b("hideMetadata", "hideMetadataOnly"),
                        guard.protectedMode(),
                        guard.activeDesigners().size());
            case "graph":
                return e.getGraph(
                        p,
                        id,
                        Math.min(2000, Math.max(1, a.n("limit", 150))),
                        a.s("branch", "branchFilter"),
                        a.s("search"));
            case "commit.detail":
                return e.getCommitDetail(p, id, required(sha));
            case "branches":
                return e.getBranches(p);
            case "worktrees":
                return e.listWorktrees(p);
            case "worktree.resources":
                return e.listWorktreeResources(p, tree(p, a));
            case "conflicts.list":
                if (!e.isRepository(p))
                    return new ConflictListResponse(id, false, List.of());
                return e.listConflicts(p, id);
            case "conflicts.resolve": {
                String path = required(a.s("path"));
                file(p, path);
                if (IgnitionResourceClassifier.sensitiveReason(path) != null)
                    throw new IllegalArgumentException("Sensitive content is unavailable");
                if ("MANUAL".equals(a.s("strategy")) && !a.b("allowInvalidJson")) {
                    var invalid = WorktreeFiles.validateJson(path, a.raw("content"));
                    if (invalid != null) return invalid;
                }
                detail = Integer.toString(e.resolveConflict(p, path, a.s("strategy"), a.raw("content")));
                break;
            }
            case "conflicts.complete":
                detail = e.completeMerge(p, msg, a.s("authorName"), a.s("authorEmail"));
                break;
            case "conflicts.abort":
                e.abortMerge(p);
                break;
            case "pr.link": {
                String url = e.listRemotes(p).stream().filter(r -> r.name().equals(remote))
                        .map(RemoteInfo::fetchUrl).filter(Objects::nonNull).findFirst().orElse(null);
                if (branch == null) branch = e.getStatus(p, id, false, false, 0).branch();
                return PullRequestLinks.build(remote, url, branch,
                        Objects.requireNonNullElse(a.s("baseBranch"), "main"));
            }
            case "diff.semantic":
            case "diff":
                {
                    String path = a.s("relativePath", "resourceRelativePath", "path");
                    if (IgnitionResourceClassifier.sensitiveReason(path) != null)
                        throw new IllegalArgumentException("Sensitive content is unavailable");
                    file(p, path);
                    var diff = e.getDiff(
                            p,
                            id,
                            path,
                            a.b("staged"),
                            sha,
                            a.s("worktreePath") == null ? null : tree(p, a));
                    return action.equals("diff.semantic")
                            ? SemanticIgnitionDiff.diff(diff.path(), diff.oldContent(), diff.newContent())
                            : diff;
                }
            case "stashes":
                return e.listStashes(p);
            case "remotes":
                {
                    List<RemoteInfo> out = new ArrayList<>();
                    for (var r : e.listRemotes(p)) {
                        String user = store.username(id, r.name());
                        out.add(
                                new RemoteInfo(
                                        r.name(), r.fetchUrl(), r.pushUrl(),
                                        user != null || store.hasSshKey(id, r.name()), user));
                    }
                    return out;
                }
            case "repo.init":
                {
                    Path ignore = safe(p, ".gitignore");
                    if (!Files.exists(ignore) || a.b("createGitignore"))
                        Files.writeString(
                                ignore,
                                IgnitionResourceClassifier.IGNITION_83_GITIGNORE_TEMPLATE
                                        + "\ngit-studio-credentials*\ngit-studio-ssh*\nknown_hosts\n");
                    e.initRepo(p, a.s("defaultBranch", "initialBranch"));
                    if (!a.b("initialCommit")) break;
                }
            case "stage":
            case "unstage":
            case "discard":
                {
                    boolean init = action.equals("repo.init"),
                            unstage = action.equals("unstage"),
                            discard = action.equals("discard");
                    Set<String> selected = new LinkedHashSet<>();
                    if (a.j.has("paths"))
                        for (var item : a.j.getAsJsonArray("paths")) {
                            String path = item.getAsString();
                            file(p, path);
                            selected.add(path);
                        }
                    List<String> paths = new ArrayList<>();
                    for (var f : e.getStatus(p, id, false, false, 0).files()) {
                        if (f.staged() != unstage) continue;
                        if (init
                                || !discard && a.b("all")
                                || selected.stream()
                                        .anyMatch(
                                                x ->
                                                        x.equals(f.path())
                                                                || f.path().startsWith(x + "/"))) {
                            file(p, f.path());
                            paths.add(f.path());
                            if (unstage && f.oldPath() != null) {
                                file(p, f.oldPath());
                                paths.add(f.oldPath());
                            }
                        }
                    }
                    if (unstage) e.unstage(p, paths);
                    else if (discard) e.discard(p, paths);
                    else {
                        var blocked =
                                paths.stream()
                                        .filter(
                                                x ->
                                                        IgnitionResourceClassifier.sensitiveReason(
                                                                        x)
                                                                != null)
                                        .toList();
                        if (!blocked.isEmpty() && !force && !a.b("forceSensitive"))
                            return new ActionResponse(
                                    false,
                                    "Sensitive files",
                                    "WARNING_SENSITIVE",
                                    null,
                                    false,
                                    List.of(),
                                    blocked);
                        e.stage(p, paths);
                        if (init) detail = e.commit(p, "Initial commit", false, null, null);
                    }
                    break;
                }
            case "commit":
                detail = e.commit(p, msg, a.b("amend"), a.s("authorName"), a.s("authorEmail"));
                break;
            case "branch.create":
                e.createBranch(p, name, start, checkout);
                break;
            case "branch.checkout":
                e.checkoutBranch(p, branch);
                break;
            case "branch.delete":
                e.deleteBranch(p, name, force);
                break;
            case "branch.merge":
                detail = e.mergeBranch(p, a.s("sourceBranch", "branch", "name"));
                break;
            case "commit.cherryPick":
                detail = e.cherryPick(p, sha);
                break;
            case "commit.revert":
                detail = e.revertCommit(p, sha);
                break;
            case "tag.create":
                e.createTag(p, name, sha, msg);
                break;
            case "worktree.add":
                detail =
                        e.addWorktree(p, base, name, a.s("branch"), start, a.b("createBranch"))
                                .path();
                break;
            case "worktree.remove":
                e.removeWorktree(p, tree(p, a), force);
                break;
            case "worktree.lock":
                e.lockWorktree(p, tree(p, a), a.s("reason"));
                break;
            case "worktree.unlock":
                e.unlockWorktree(p, tree(p, a));
                break;
            case "worktree.prune":
                detail = String.valueOf(e.pruneWorktrees(p));
                break;
            case "worktree.importResource":
                copy(p, tree(p, a), a.s("relativePath", "resourceRelativePath"));
                break;
            case "stash.push":
                e.pushStash(p, msg, a.b("includeUntracked"));
                break;
            case "stash.pop":
                e.popStash(p, a.n("index", 0));
                break;
            case "stash.drop":
                e.dropStash(p, a.n("index", 0));
                break;
            case "remote.add":
                {
                    String url = required(a.s("url"));
                    if (!url.matches("https?://[^/@]+/[^?#]+|ssh://[^ ]+|git@[^:]+:.+"))
                        throw new IllegalArgumentException("Invalid remote");
                    if (e.listRemotes(p).stream().anyMatch(r -> r.name().equals(remote)))
                        throw new IllegalArgumentException("Remote exists");
                    String keyId = a.s("sshKeyId");
                    if (keyId != null && store.listSshKeys().stream().noneMatch(k -> k.id().equals(keyId)))
                        throw new IllegalArgumentException("Unknown SSH key");
                    e.addRemote(p, remote, url);
                    try {
                        store.put(id, remote, new GitEngine.RemoteAuth(a.s("username"), a.s("token")));
                        store.setRemoteSshKey(id, remote, keyId);
                    } catch (Exception ex) {
                        e.removeRemote(p, remote);
                        store.remove(id, remote);
                        throw ex;
                    }
                    break;
                }
            case "remote.remove":
                e.removeRemote(p, remote);
                store.remove(id, remote);
                break;
            case "remote.fetch":
            case "remote.pull":
            case "remote.push":
                {
                    var target = e.listRemotes(p).stream().filter(r -> r.name().equals(remote))
                            .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown remote"));
                    var url = action.equals("remote.push") ? target.pushUrl() : target.fetchUrl();
                    var auth = url != null && (url.startsWith("https://") || url.startsWith("http://"))
                            ? store.get(id, remote) : store.getSshAuth(id, remote);
                    detail =
                            switch (action) {
                                case "remote.fetch" -> e.fetch(p, remote, auth);
                                case "remote.pull" -> e.pull(p, remote, a.s("branch"), auth);
                                default ->
                                        e.push(
                                                p,
                                                remote,
                                                a.s("branch"),
                                                a.b("setUpstream"),
                                                a.b("forceWithLease"),
                                                auth);
                            };
                    break;
                }
            case "rescan":
                live = true;
                break;
            default:
                throw new IllegalArgumentException("Unknown action");
        }
        if (live) guard.rescan(id);
        return new ActionResponse(true, "OK", "OK", detail, live, List.of(), List.of());
    }
}
