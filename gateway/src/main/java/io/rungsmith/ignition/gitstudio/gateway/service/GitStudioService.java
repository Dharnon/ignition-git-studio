package io.rungsmith.ignition.gitstudio.gateway.service;

import static io.rungsmith.ignition.gitstudio.common.Constants.*;
import static io.rungsmith.ignition.gitstudio.gateway.engine.EngineSupport.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import com.inductiveautomation.ignition.common.gson.*;
import com.inductiveautomation.ignition.common.model.ApplicationScope;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceClassifier;
import io.rungsmith.ignition.gitstudio.common.ignition.IgnitionResourceValidator;
import io.rungsmith.ignition.gitstudio.common.ignition.SecretContentScanner;
import io.rungsmith.ignition.gitstudio.common.ignition.SemanticIgnitionDiff;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevWalk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public final class GitStudioService {
    private static final Logger LOG = LoggerFactory.getLogger(GitStudioService.class);
    private static final String MODULE_VERSION = "0.5.0";
    private static final Set<String> SECURITY_AUDIT_CODES = Set.of(
            "RBAC_DENIED", "WORKTREE_OWNERSHIP_DENIED", "SELF_APPROVAL_DENIED", "SECRET_DETECTED");

    public static final class PreviewAccessDeniedException extends SecurityException {
        private final String code;

        public PreviewAccessDeniedException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public record CallerContext(
            String actor,
            String actorHost,
            int scope,
            boolean apiTokenAuth,
            Set<String> roles,
            String projectName,
            boolean verified) {
        public CallerContext {
            roles = roles == null ? Set.of() : Set.copyOf(roles);
        }

        public CallerContext(String actor, String actorHost, int scope, boolean apiTokenAuth) {
            this(actor, actorHost, scope, apiTokenAuth, Set.of(), null, true);
        }
    }

    public record WorktreeValidationResponse(
            boolean valid,
            List<ValidationIssue> issues,
            List<SecretFinding> secretFindings) {}

    private static final CallerContext SYSTEM =
            new CallerContext("system", "", ApplicationScope.GATEWAY, false, Set.of(), null, true);

    public static final Set<String> READ_ACTIONS = Set.of(
            "overview", "status", "graph", "commit.detail", "branches", "worktrees",
            "worktree.resources", "diff", "stashes", "remotes", "conflicts.list", "ssh.list",
            "ssh.knownHosts.list", "diff.semantic", "pr.link", "agent.manifest", "agent.worktrees",
            "agent.listFiles", "agent.readFile", "agent.validate", "agent.mergePreview",
            "agent.listPreviews", "agent.previewImage");

    public static final Set<String> WRITE_ACTIONS = Set.of(
            "repo.init", "stage", "unstage", "discard", "commit", "branch.create", "branch.checkout",
            "branch.delete", "branch.merge", "commit.cherryPick", "commit.revert", "commit.restoreFile",
            "tag.create", "worktree.add", "worktree.remove", "worktree.lock", "worktree.unlock",
            "worktree.prune", "worktree.importResource", "stash.push", "stash.pop", "stash.drop",
            "remote.add", "remote.remove", "remote.fetch", "remote.pull", "remote.push", "rescan",
            "conflicts.resolve", "conflicts.complete", "conflicts.abort", "ssh.generate", "ssh.import",
            "ssh.delete", "ssh.knownHosts.add", "ssh.knownHosts.remove", "agent.claim", "agent.status",
            "agent.renewLease", "agent.commit", "agent.approve", "agent.promote", "agent.writeFile",
            "agent.deleteFile", "agent.uploadPreview", "agent.deletePreview");

    public static final Map<String, String> AGENT_ROUTES;

    static {
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("agent.manifest", "/api/agent/manifest");
        routes.put("agent.worktrees", "/api/agent/worktrees");
        routes.put("agent.claim", "/api/agent/worktree/claim");
        routes.put("agent.listFiles", "/api/agent/worktree/files");
        routes.put("agent.readFile", "/api/agent/worktree/file");
        routes.put("agent.writeFile", "/api/agent/worktree/file");
        routes.put("agent.deleteFile", "/api/agent/worktree/delete-file");
        routes.put("agent.validate", "/api/agent/worktree/validate");
        routes.put("agent.mergePreview", "/api/agent/worktree/merge-preview");
        routes.put("agent.renewLease", "/api/agent/worktree/renew-lease");
        routes.put("agent.listPreviews", "/api/agent/worktree/previews");
        routes.put("agent.previewImage", "/api/agent/worktree/preview-image-data");
        routes.put("agent.uploadPreview", "/api/agent/worktree/preview");
        routes.put("agent.deletePreview", "/api/agent/worktree/preview/delete");
        routes.put("agent.status", "/api/agent/worktree/status");
        routes.put("agent.commit", "/api/agent/worktree/commit");
        routes.put("agent.approve", "/api/agent/worktree/approve");
        routes.put("agent.promote", "/api/agent/worktree/promote");
        AGENT_ROUTES = Collections.unmodifiableMap(routes);
    }

    private final PureJavaWorktreeManager trees = new PureJavaWorktreeManager();
    private final Path data, base;
    private final GitEngine e;
    private final CredentialStore store;
    private final IgnitionSafetyGuard guard;
    private final Map<String, ReentrantReadWriteLock> locks = new ConcurrentHashMap<>();

    public GitStudioService(
            Path data, GitEngine e, CredentialStore store, IgnitionSafetyGuard guard) {
        this.data = data.toAbsolutePath().normalize();
        base = this.data.resolve(WORKTREES_DIR_NAME);
        this.e = e;
        this.store = store;
        this.guard = guard;
    }

    public void recordSecurityAudit(
            String actor, String actorHost, int scope, String action, String repoId, String code) {
        guard.recordAudit(actor, actorHost, scope, action, repoId, code, false, true);
    }

    public byte[] readPreviewImageBytes(
            String repoId, String worktreePath, String captureId, String kind, CallerContext caller)
            throws Exception {
        String auditActor = caller == null ? "anonymous" : Objects.toString(caller.actor(), "anonymous");
        String auditHost = caller == null ? "" : Objects.toString(caller.actorHost(), "");
        int auditScope = caller == null ? ApplicationScope.GATEWAY : caller.scope();
        AccessPolicy.Decision decision = AccessPolicy.authorize(caller, "agent.previewImage");
        if (!decision.allowed()) {
            recordSecurityAudit(auditActor, auditHost, auditScope, "agent.previewImage",
                    Objects.requireNonNullElse(repoId, GATEWAY_DATA_REPO_ID), "RBAC_DENIED");
            throw new PreviewAccessDeniedException("RBAC_DENIED", decision.reason());
        }
        if (repoId == null || repoId.isBlank()) {
            throw new IllegalArgumentException("Missing required repoId");
        }
        Path repo = repos().get(repoId);
        if (repo == null) {
            throw new IllegalArgumentException("Unknown repository");
        }
        boolean agentOnly = decision.agentOnly();
        if (agentOnly && !AccessPolicy.isAgentAllowedRepo(repoId)) {
            recordSecurityAudit(auditActor, auditHost, auditScope, "agent.previewImage",
                    repoId, "RBAC_DENIED");
            throw new PreviewAccessDeniedException(
                    "RBAC_DENIED", "Agent is not authorized to access repository " + repoId);
        }
        String validId = WorktreePreviewStore.validateCaptureId(captureId);
        String validKind = WorktreePreviewStore.validateKind(kind);

        JsonObject wtJson = new JsonObject();
        wtJson.addProperty("worktreePath", required(worktreePath));
        Args wtArgs = new Args(wtJson);

        var lock = locks.computeIfAbsent(repoId, k -> new ReentrantReadWriteLock()).readLock();
        lock.lock();
        try {
            validate(repo);
            WorktreeInfo wt = worktree(repo, wtArgs);
            Path wtPath = Path.of(wt.path());
            ActionResponse denied = checkOwnership(caller, metadata(repo, wtPath, null), agentOnly);
            if (denied != null) {
                recordSecurityAudit(auditActor, auditHost, auditScope, "agent.previewImage",
                        repoId, denied.code());
                throw new PreviewAccessDeniedException(denied.code(), denied.message());
            }
            Path adminDir = trees.resolveWorktreeAdminDir(repo, wtPath);
            return WorktreePreviewStore.readImageBytes(adminDir, validId, validKind);
        } finally {
            lock.unlock();
        }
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

        List<String> stringList(String key) {
            if (!j.has(key) || j.get(key).isJsonNull() || !j.get(key).isJsonArray()) return List.of();
            List<String> out = new ArrayList<>();
            for (JsonElement el : j.getAsJsonArray(key)) {
                if (el != null && el.isJsonPrimitive() && !el.getAsString().isBlank()) {
                    out.add(IgnitionResourceClassifier.normalize(el.getAsString()));
                }
            }
            return List.copyOf(out);
        }

        List<String> rawStringList(String key) {
            if (!j.has(key) || j.get(key).isJsonNull() || !j.get(key).isJsonArray()) return List.of();
            List<String> out = new ArrayList<>();
            for (JsonElement el : j.getAsJsonArray(key)) {
                if (el != null && el.isJsonPrimitive() && !el.getAsString().isBlank()) {
                    out.add(el.getAsString());
                }
            }
            return List.copyOf(out);
        }

        VisualPreviewMetrics metrics(String key) {
            if (!j.has(key) || j.get(key).isJsonNull() || !j.get(key).isJsonObject()) return null;
            return GitJson.fromJson(j.get(key).toString(), VisualPreviewMetrics.class);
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
        return overview(false);
    }

    private OverviewResponse overview(boolean agentOnly) throws Exception {
        List<RepoSummary> out = new ArrayList<>();
        var sessions = guard.activeDesigners();
        for (var r : repos().entrySet()) {
            var id = r.getKey();
            if (agentOnly && !AccessPolicy.isAgentAllowedRepo(id)) continue;
            var p = r.getValue();
            var lock = locks.computeIfAbsent(id, k -> new ReentrantReadWriteLock()).readLock();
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
                    try (var g = Git.open(p.toFile())) {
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

    private static ActionResponse denied(String code, String message) {
        return new ActionResponse(false, message, code, null, false, List.of(), List.of());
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
        if (action == null || action.isBlank()) {
            guard.recordAudit(
                    caller == null ? "anonymous" : Objects.toString(caller.actor(), "anonymous"),
                    caller == null ? "" : Objects.toString(caller.actorHost(), ""),
                    caller == null ? ApplicationScope.GATEWAY : caller.scope(),
                    "unknown", GATEWAY_DATA_REPO_ID, "RBAC_DENIED", false, true);
            return denied("RBAC_DENIED", "Action is not permitted");
        }
        Args a = new Args(json == null ? new JsonObject() : json);
        boolean mutation = WRITE_ACTIONS.contains(action);
        String target = GATEWAY_DATA_REPO_ID;
        String code = "ERROR";
        boolean ok = false;
        String auditActor = caller == null ? "anonymous" : Objects.toString(caller.actor(), "anonymous");
        String auditHost = caller == null ? "" : Objects.toString(caller.actorHost(), "");
        int auditScope = caller == null ? ApplicationScope.GATEWAY : caller.scope();
        try {
            // Central deny-by-default authorization matrix (unmapped/unknown actions denied).
            AccessPolicy.Decision decision = AccessPolicy.authorize(caller, action);
            if (!decision.allowed()) {
                code = "RBAC_DENIED";
                return denied("RBAC_DENIED", decision.reason());
            }
            if (!READ_ACTIONS.contains(action) && !WRITE_ACTIONS.contains(action)) {
                code = "RBAC_DENIED";
                return denied("RBAC_DENIED", "Action is not permitted");
            }
            boolean agentOnly = decision.agentOnly();

            Path repo = null;
            if (!action.startsWith("ssh.") && !action.equals("overview") && !action.equals("agent.manifest")) {
                String id = a.s("repoId");
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException("Missing required repoId");
                }
                repo = repos().get(id);
                if (repo == null) throw new IllegalArgumentException("Unknown repository");
                target = id;
                if (agentOnly && !AccessPolicy.isAgentAllowedRepo(id)) {
                    code = "RBAC_DENIED";
                    return denied("RBAC_DENIED", "Agent is not authorized to access repository " + id);
                }
            }

            Object result = run(action, a, target, repo, caller, agentOnly);
            if (result instanceof ActionResponse response) {
                code = response.code();
                ok = response.ok();
            } else {
                code = "OK";
                ok = true;
            }
            return result;
        } finally {
            boolean securityFailure = SECURITY_AUDIT_CODES.contains(code);
            if (mutation || securityFailure) {
                guard.recordAudit(auditActor, auditHost, auditScope, action, target, code, ok, securityFailure);
            }
        }
    }

    private Object run(
            String action, Args a, String id, Path p, CallerContext caller, boolean agentOnly)
            throws Exception {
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
                case "ssh.knownHosts.list" -> store.listKnownHosts();
                case "ssh.knownHosts.add" -> store.addKnownHost(
                        required(a.s("host")), required(a.s("keyType")), required(a.s("keyBase64", "key")));
                case "ssh.knownHosts.remove" -> {
                    boolean removed = store.removeKnownHost(required(a.s("host")));
                    yield new ActionResponse(true,
                            removed ? "Known host removed" : "Known host not found",
                            "OK", null, false, List.of(), List.of());
                }
                default -> denied("RBAC_DENIED", "Action is not permitted");
            };
        }
        if ("overview".equals(action)) return overview(agentOnly);
        if ("agent.manifest".equals(action)) {
            var ids = repos().entrySet().stream()
                    .filter(r -> e.isRepository(r.getValue()))
                    .map(Map.Entry::getKey)
                    .filter(repoId -> !agentOnly || AccessPolicy.isAgentAllowedRepo(repoId))
                    .toList();
            return new AgentManifestResponse(MODULE_VERSION, API_BASE_PATH, "X-Ignition-API-Token",
                    base.toString(), ids, AGENT_ROUTES.values().stream().sorted().toList(),
                    "Send your API token on each request. Always pass explicit repoId. "
                    + "POST claim with repoId, agentName and task (optional reservedResources). "
                    + "Use GET files (paginated), GET/POST file, GET validate, and GET merge-preview. "
                    + "POST commit with worktreePath, message and markReady=true. "
                    + "A human REVIEWER/ADMIN must SHA-approve before a RELEASER/ADMIN promotes with mode=merge.");
        }
        var rwLock = locks.computeIfAbsent(id, k -> new ReentrantReadWriteLock());
        var lock = READ_ACTIONS.contains(action) ? rwLock.readLock() : rwLock.writeLock();
        lock.lock();
        try {
            validate(p);
            return perform(action, id, p, a, caller, agentOnly);
        } catch (MergeConflictException ex) {
            var paths = ex.conflictedPaths();
            return new ActionResponse(false, ex.getMessage(), "MERGE_CONFLICT",
                    String.join(", ", paths), false, List.of(), paths);
        } catch (WorktreePreviewStore.InvalidPreviewImageException ex) {
            return new ActionResponse(false, safeMessage(ex), "INVALID_PREVIEW_IMAGE",
                    null, false, List.of(), List.of());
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

    private static long leaseTtlSeconds() {
        return Math.max(60L, Long.getLong("gitstudio.worktreeLeaseSeconds", 14400L));
    }

    private static int maxWorktreesPerRepo() {
        return Math.max(1, Integer.getInteger("gitstudio.maxWorktreesPerRepo", 16));
    }

    private AgentWorktreeMeta metadata(Path p, Path t, String branch) throws Exception {
        var meta = t == null ? null : trees.readAgentMeta(p, t);
        if (meta != null) return meta;
        if (branch == null) branch = e.getStatus(p, "", false, false, 0).branch();
        return new AgentWorktreeMeta("human", "", "WORKING", 0, 0,
                Objects.requireNonNullElse(branch, "main"), null,
                null, null, null, null, null, null, null, null, List.of());
    }

    private static boolean ownsWorktree(CallerContext caller, AgentWorktreeMeta meta) {
        if (caller == null || caller.actor() == null || caller.actor().isBlank()) return false;
        if (meta == null || meta.ownerPrincipal() == null || meta.ownerPrincipal().isBlank()) return false;
        return caller.actor().equalsIgnoreCase(meta.ownerPrincipal());
    }

    private static ActionResponse checkOwnership(CallerContext caller, AgentWorktreeMeta meta, boolean agentOnly) {
        if (agentOnly && !ownsWorktree(caller, meta)) {
            return denied("WORKTREE_OWNERSHIP_DENIED", "Worktree is owned by another principal");
        }
        return null;
    }

    private static ActionResponse checkLease(AgentWorktreeMeta meta, boolean agentOnly) {
        if (agentOnly && meta != null && meta.leaseExpiresEpochSeconds() != null
                && now() > meta.leaseExpiresEpochSeconds()) {
            return new ActionResponse(
                    false, "Worktree lease expired; renew lease before editing or committing",
                    "LEASE_EXPIRED", null, false, List.of(), List.of());
        }
        return null;
    }

    private static ActionResponse checkExpectedHeadSha(WorktreeInfo wt, Args a) {
        String expected = a.s("expectedHeadSha", "expectedSha");
        if (expected != null && !expected.equals(wt.headSha())) {
            return new ActionResponse(
                    false, "Worktree HEAD changed", "STALE_REVISION",
                    wt.headSha(), false, List.of(), List.of());
        }
        return null;
    }

    private static AgentWorktreeMeta clearApproval(AgentWorktreeMeta meta) {
        return new AgentWorktreeMeta(
                meta.agentName(), meta.task(), meta.status(),
                meta.createdEpochSeconds(), now(), meta.baseBranch(), meta.note(),
                meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                meta.leaseExpiresEpochSeconds(),
                null, null, null, null,
                meta.reservedResources() == null ? List.of() : meta.reservedResources());
    }

    private void invalidateApproval(Path p, Path t) throws Exception {
        var meta = trees.readAgentMeta(p, t);
        if (meta != null && (meta.approvedSha() != null || meta.approvedBy() != null
                || meta.approvedEpochSeconds() != null || meta.approvedBaseSha() != null)) {
            trees.writeAgentMeta(p, t, clearApproval(meta));
        }
    }

    private Map<String, AgentWorktreeMeta> allMetas(Path p, List<WorktreeInfo> wts, String branch)
            throws Exception {
        Map<String, AgentWorktreeMeta> map = new HashMap<>();
        for (var wt : wts) {
            if (wt.main() || wt.prunable()) continue;
            Path wtPath = Path.of(wt.path()).toAbsolutePath().normalize();
            map.put(wtPath.toString(), metadata(p, wtPath, branch));
        }
        return map;
    }

    private AgentWorktreeInfo agentInfo(
            Path p,
            WorktreeInfo wt,
            StatusResponse live,
            List<WorktreeInfo> siblings,
            Map<String, AgentWorktreeMeta> metas) throws Exception {
        Path t = wt.prunable() ? null : Path.of(wt.path());
        var meta = t == null ? metadata(p, null, live.branch())
                : metas.getOrDefault(t.toAbsolutePath().normalize().toString(), metadata(p, t, live.branch()));
        String branch = meta.baseBranch();
        if (branch == null || branch.isBlank())
            branch = Objects.requireNonNullElse(live.branch(), "main");
        var changed = t == null ? List.<WorktreeResourceInfo>of()
                : e.listWorktreeResources(p, t).stream()
                        .filter(r -> !"SAME".equals(r.liveComparison())).toList();
        boolean conflicts = changed.stream().anyMatch(r -> live.files().stream().anyMatch(f ->
                overlaps(r.relativePath(), f.path()) || overlaps(r.relativePath(), f.oldPath())));
        MergePreviewResult preview = null;
        if (t != null) {
            try {
                preview = trees.mergePreview(p, t, siblings, metas);
                if (!preview.clean()) conflicts = true;
            } catch (Exception ignored) {
                preview = null;
            }
        }
        return new AgentWorktreeInfo(wt, meta, trees.aheadOfBase(p, wt, branch), changed, conflicts, preview);
    }

    private static boolean overlaps(String resource, String file) {
        return file != null && (file.equals(resource) || file.startsWith(resource + "/"));
    }

    private static boolean resourcesOverlap(String a, String b) {
        if (a == null || b == null) return false;
        return a.equals(b) || a.startsWith(b + "/") || b.startsWith(a + "/");
    }

    private Object claim(Path p, String id, Args a, CallerContext caller) throws Exception {
        var live = e.getStatus(p, id, false, false, 0);
        var existingWts = e.listWorktrees(p);
        long activeCount = existingWts.stream().filter(w -> !w.main() && !w.prunable()).count();
        int maxWts = maxWorktreesPerRepo();
        if (activeCount >= maxWts) {
            return new ActionResponse(
                    false, "Maximum worktrees per repository exceeded (" + maxWts + ")",
                    "LIMIT_EXCEEDED", null, false, List.of(), List.of());
        }

        List<String> requestedReserved = a.stringList("reservedResources");
        if (!requestedReserved.isEmpty()) {
            var metas = allMetas(p, existingWts, live.branch());
            List<String> conflicts = new ArrayList<>();
            for (var meta : metas.values()) {
                if ("MERGED".equals(meta.status()) || "ABANDONED".equals(meta.status())) continue;
                List<String> otherReserved = meta.reservedResources() == null ? List.of() : meta.reservedResources();
                for (String reqRes : requestedReserved) {
                    for (String othRes : otherReserved) {
                        if (resourcesOverlap(reqRes, othRes)) conflicts.add(reqRes);
                    }
                }
            }
            if (!conflicts.isEmpty()) {
                return new ActionResponse(
                        false, "Requested resource is reserved by an active sibling worktree",
                        "RESOURCE_RESERVED", String.join(", ", conflicts), false, List.of(), conflicts);
            }
        }

        String agent = slug(a.s("agentName"), "agent");
        String task = Objects.requireNonNullElse(a.s("task"), "task");
        String topic = slug(task, "task");
        if (topic.length() > 100) topic = topic.substring(0, 100);
        String start = Objects.requireNonNullElse(a.s("baseRef"),
                Objects.requireNonNullElse(live.branch(), "HEAD"));
        String name = a.s("name"), branch = a.s("branch");
        var names = new HashSet<String>();
        for (var wt : existingWts) if (!wt.main()) names.add(wt.name());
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
        var meta = new AgentWorktreeMeta(
                agent, task, "WORKING", now, now, start, null,
                caller.actor(), UUID.randomUUID().toString(), live.headSha(),
                now + leaseTtlSeconds(), null, null, null, null, requestedReserved);
        trees.writeAgentMeta(p, Path.of(wt.path()), meta);
        guard.notifyDesigners();
        var allWts = e.listWorktrees(p);
        var allMetas = allMetas(p, allWts, live.branch());
        return new AgentClaimResponse(true, "Worktree claimed", "OK",
                agentInfo(p, wt, live, allWts, allMetas));
    }

    private void updateStatus(
            Path p, Path t, AgentWorktreeMeta meta, String status, String note, boolean clearApp)
            throws Exception {
        if (!Set.of("WORKING", "READY", "MERGED", "ABANDONED").contains(status))
            throw new IllegalArgumentException("Invalid worktree status");
        trees.writeAgentMeta(p, t, new AgentWorktreeMeta(
                meta.agentName(), meta.task(), status,
                meta.createdEpochSeconds(), now(), meta.baseBranch(),
                note == null ? meta.note() : note,
                meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                meta.leaseExpiresEpochSeconds(),
                clearApp ? null : meta.approvedSha(),
                clearApp ? null : meta.approvedBy(),
                clearApp ? null : meta.approvedEpochSeconds(),
                clearApp ? null : meta.approvedBaseSha(),
                meta.reservedResources() == null ? List.of() : meta.reservedResources()));
    }

    private Set<String> changedPathsForValidation(Path p, Path t, AgentWorktreeMeta meta)
            throws Exception {
        Set<String> paths = new TreeSet<>();
        paths.addAll(e.listWorktreeDirtyPaths(p, t));
        String baseSha = meta == null ? null : meta.baseSha();
        if (baseSha != null && !baseSha.isBlank()) {
            try (var git = Git.open(p.toFile()); var walk = new RevWalk(git.getRepository());
                    var fmt = new DiffFormatter(OutputStream.nullOutputStream())) {
                var db = git.getRepository();
                ObjectId baseId = db.resolve(baseSha + "^{commit}");
                var wts = e.listWorktrees(p);
                String wtSha = wts.stream()
                        .filter(w -> !w.main() && w.path().equals(t.toAbsolutePath().normalize().toString()))
                        .map(WorktreeInfo::headSha).findFirst().orElse(null);
                if (baseId != null && wtSha != null) {
                    ObjectId headId = ObjectId.fromString(wtSha);
                    if (!baseId.equals(headId)) {
                        fmt.setRepository(db);
                        var baseCommit = walk.parseCommit(baseId);
                        var headCommit = walk.parseCommit(headId);
                        for (var entry : fmt.scan(baseCommit.getTree(), headCommit.getTree())) {
                            if (entry.getChangeType() != DiffEntry.ChangeType.DELETE) {
                                paths.add(entry.getNewPath());
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                // Fall back to dirty paths if base commit is unavailable.
            }
        }
        return paths;
    }

    private WorktreeValidationResponse validateWorktreePaths(Path t, Collection<String> relPaths)
            throws IOException {
        List<ValidationIssue> issues = new ArrayList<>();
        List<SecretFinding> secrets = new ArrayList<>();
        Set<String> namedQueryDirs = new TreeSet<>();

        for (String rel : relPaths) {
            if (WorktreeFiles.blocked(rel)) continue;
            Path file;
            try {
                file = safe(t, rel);
            } catch (IllegalArgumentException ex) {
                issues.add(new ValidationIssue(rel, "INVALID_PATH", 1, 1, ex.getMessage()));
                continue;
            }
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) continue;
            if (Files.size(file) > WorktreeFiles.LIMIT) continue;
            byte[] data;
            try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                data = in.readNBytes(WorktreeFiles.LIMIT + 1);
            }
            if (data.length > WorktreeFiles.LIMIT || WorktreeFiles.binary(data)) continue;
            String content = new String(data, UTF_8);
            secrets.addAll(SecretContentScanner.scan(rel, content));
            var report = IgnitionResourceValidator.validateFile(
                    rel, content, WorktreeFiles.listSiblingFileNames(file));
            if (!report.valid()) issues.addAll(report.issues());

            String norm = IgnitionResourceClassifier.normalize(rel);
            if (norm.contains("ignition/named-query/")) {
                int slash = norm.lastIndexOf('/');
                if (slash > 0) namedQueryDirs.add(norm.substring(0, slash));
            }
        }

        for (String nqDir : namedQueryDirs) {
            Path dir = safe(t, nqDir);
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
            Map<String, String> byName = new LinkedHashMap<>();
            try (var stream = Files.list(dir)) {
                for (Path child : stream.toList()) {
                    if (!Files.isRegularFile(child, NOFOLLOW_LINKS)) continue;
                    String fn = child.getFileName().toString();
                    if (fn.equals("resource.json") || fn.equals("query.sql")) {
                        byName.put(fn, Files.readString(child, UTF_8));
                    }
                }
            }
            var nqReport = IgnitionResourceValidator.validateNamedQueryDir(nqDir, byName);
            if (!nqReport.valid()) {
                for (ValidationIssue issue : nqReport.issues()) {
                    if (issues.stream().noneMatch(i ->
                            i.path().equals(issue.path()) && i.rule().equals(issue.rule()))) {
                        issues.add(issue);
                    }
                }
            }
        }

        return new WorktreeValidationResponse(
                issues.isEmpty() && secrets.isEmpty(),
                List.copyOf(issues),
                List.copyOf(secrets));
    }

    private WorktreeValidationResponse validateWorktree(Path p, Path t, AgentWorktreeMeta meta)
            throws Exception {
        Set<String> targets = changedPathsForValidation(p, t, meta);
        if (targets.isEmpty()) {
            Files.walkFileTree(t, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(t)) {
                        String rel = t.relativize(dir).toString().replace(File.separatorChar, '/');
                        if (WorktreeFiles.blocked(rel + "/")) return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        String rel = t.relativize(file).toString().replace(File.separatorChar, '/');
                        if (!WorktreeFiles.blocked(rel)) targets.add(rel);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return validateWorktreePaths(t, targets);
    }

    private ActionResponse validationFailureResponse(WorktreeValidationResponse v) {
        if (!v.secretFindings().isEmpty()) {
            var paths = v.secretFindings().stream().map(SecretFinding::path).distinct().toList();
            return WorktreeFiles.secretResponse(v.secretFindings(), paths);
        }
        boolean syntax = v.issues().stream().anyMatch(i -> i.rule().startsWith("JSON_"));
        ValidationIssue first = v.issues().get(0);
        var paths = v.issues().stream().map(ValidationIssue::path).distinct().toList();
        return new ActionResponse(
                false,
                (syntax ? "Invalid JSON syntax: " : "Validation failed: ") + first.message(),
                syntax ? "INVALID_JSON" : "VALIDATION_FAILED",
                GitJson.toJson(v),
                false,
                List.of(),
                paths);
    }

    private ActionResponse scanLivePathsForSecrets(Path p, List<String> paths) throws IOException {
        List<SecretFinding> findings = new ArrayList<>();
        for (String rel : paths) {
            Path file;
            try {
                file = safe(p, rel);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) continue;
            if (Files.size(file) > WorktreeFiles.LIMIT) continue;
            byte[] data;
            try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                data = in.readNBytes(WorktreeFiles.LIMIT + 1);
            }
            if (data.length > WorktreeFiles.LIMIT || WorktreeFiles.binary(data)) continue;
            findings.addAll(SecretContentScanner.scan(rel, new String(data, UTF_8)));
        }
        if (findings.isEmpty()) return null;
        return WorktreeFiles.secretResponse(
                findings, findings.stream().map(SecretFinding::path).distinct().toList());
    }

    private ActionResponse scanStagedIndexForSecrets(Path p) {
        if (!e.isRepository(p)) return null;
        List<SecretFinding> findings = new ArrayList<>();
        try (var git = Git.open(p.toFile())) {
            var db = git.getRepository();
            var index = db.readDirCache();
            for (int i = 0; i < index.getEntryCount(); i++) {
                var entry = index.getEntry(i);
                if (entry.getStage() != 0) continue;
                String rel = entry.getPathString();
                if (WorktreeFiles.blocked(rel)) continue;
                var loader = db.open(entry.getObjectId(), Constants.OBJ_BLOB);
                if (loader.getSize() > WorktreeFiles.LIMIT) continue;
                byte[] data = loader.getCachedBytes(WorktreeFiles.LIMIT);
                if (WorktreeFiles.binary(data)) continue;
                findings.addAll(SecretContentScanner.scan(rel, new String(data, UTF_8)));
            }
        } catch (Exception ex) {
            LOG.warn("Could not scan staged index for secrets ({})", ex.getClass().getSimpleName());
            return null;
        }
        if (findings.isEmpty()) return null;
        return WorktreeFiles.secretResponse(
                findings, findings.stream().map(SecretFinding::path).distinct().toList());
    }

    private ActionResponse commitAgent(Path p, Args a, CallerContext caller, boolean agentOnly)
            throws Exception {
        var wt = worktree(p, a);
        Path t = Path.of(wt.path());
        var meta = metadata(p, t, null);
        ActionResponse denied = checkOwnership(caller, meta, agentOnly);
        if (denied != null) return denied;
        ActionResponse expired = checkLease(meta, agentOnly);
        if (expired != null) return expired;
        ActionResponse stale = checkExpectedHeadSha(wt, a);
        if (stale != null) return stale;

        var dirtyPaths = e.listWorktreeDirtyPaths(p, t);
        var blocked = dirtyPaths.stream()
                .filter(x -> IgnitionResourceClassifier.sensitiveReason(x) != null
                        || Path.of(x).getFileName().toString().startsWith("git-studio-credentials"))
                .toList();
        if (!blocked.isEmpty() && (agentOnly || !a.b("forceSensitive", "force")))
            return new ActionResponse(false, "Sensitive files", "WARNING_SENSITIVE",
                    null, false, List.of(), blocked);

        var validation = validateWorktreePaths(t, dirtyPaths);
        if (!validation.valid()) return validationFailureResponse(validation);

        String agent = meta.agentName() == null || meta.agentName().isBlank() ? "AI Agent" : meta.agentName();
        String sha = e.commitInWorktree(p, t, required(a.s("message")),
                Objects.requireNonNullElse(a.s("authorName"), agent),
                Objects.requireNonNullElse(a.s("authorEmail"), slug(agent, "agent") + "@git-studio.local"));
        // Always invalidate approval on new commit.
        String nextStatus = a.b("markReady") ? "READY" : meta.status();
        updateStatus(p, t, meta, nextStatus, null, true);
        guard.notifyDesigners();
        return new ActionResponse(true, "Committed in worktree", "OK", sha, false, List.of(), List.of());
    }

    private ActionResponse approveWorktree(Path p, String id, Args a, CallerContext caller)
            throws Exception {
        var wt = worktree(p, a);
        Path t = Path.of(wt.path());
        var meta = metadata(p, t, null);
        if (wt.dirtyCount() > 0) {
            return new ActionResponse(false, "Worktree has uncommitted changes",
                    "WORKTREE_DIRTY", null, false, List.of(), List.of());
        }
        if (!"READY".equals(meta.status())) {
            return new ActionResponse(false, "Worktree must be in READY status before approval",
                    "NOT_READY", meta.status(), false, List.of(), List.of());
        }
        boolean isSelf = meta.ownerPrincipal() != null
                && caller.actor().equalsIgnoreCase(meta.ownerPrincipal());
        if (isSelf && (Boolean.getBoolean("gitstudio.requireIndependentReviewer") || caller.apiTokenAuth())) {
            return denied("SELF_APPROVAL_DENIED", "Independent reviewer required for approval");
        }
        String expected = a.s("expectedSha", "expectedHeadSha");
        if (expected != null && !expected.equals(wt.headSha())) {
            return new ActionResponse(false, "Worktree HEAD changed", "STALE_REVISION",
                    wt.headSha(), false, List.of(), List.of());
        }
        if (wt.headSha() == null || wt.headSha().isBlank()) {
            return new ActionResponse(false, "Worktree has no commits to approve",
                    "ERROR", null, false, List.of(), List.of());
        }
        var validation = validateWorktree(p, t, meta);
        if (!validation.valid()) return validationFailureResponse(validation);

        var live = e.getStatus(p, id, false, false, 0);
        var wts = e.listWorktrees(p);
        var metas = allMetas(p, wts, live.branch());
        var preview = trees.mergePreview(p, t, wts, metas);
        if (!preview.clean()) {
            return new ActionResponse(
                    false, "Merge preview detected conflicts", "MERGE_CONFLICT",
                    String.join(", ", preview.conflictPaths()), false, List.of(), preview.conflictPaths());
        }

        trees.writeAgentMeta(p, t, new AgentWorktreeMeta(
                meta.agentName(), meta.task(), meta.status(),
                meta.createdEpochSeconds(), now(), meta.baseBranch(), meta.note(),
                meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                meta.leaseExpiresEpochSeconds(),
                wt.headSha(), caller.actor(), now(), live.headSha(),
                meta.reservedResources() == null ? List.of() : meta.reservedResources()));
        guard.notifyDesigners();
        return new ActionResponse(true, "Approved commit " + wt.headSha(), "OK",
                wt.headSha(), false, List.of(), List.of());
    }

    private ActionResponse promote(Path p, String id, Args a) throws Exception {
        var wt = worktree(p, a);
        Path t = Path.of(wt.path());
        var meta = metadata(p, t, null);
        String mode = Objects.requireNonNullElse(a.s("mode"), "merge");
        if (!Set.of("merge", "import", "switch").contains(mode)) {
            throw new IllegalArgumentException("Invalid promotion mode");
        }
        if (!"merge".equals(mode) && !Boolean.getBoolean("gitstudio.allowLegacyPromoteModes")) {
            return new ActionResponse(
                    false, "Promotion mode '" + mode + "' is disabled by policy; use mode=merge",
                    "PROMOTE_MODE_DISABLED", mode, false, List.of(), List.of());
        }
        if (wt.dirtyCount() > 0) {
            return new ActionResponse(false, "Commit changes before promoting",
                    "WORKTREE_DIRTY", null, false, List.of(), List.of());
        }
        if (!"READY".equals(meta.status())
                || meta.approvedSha() == null
                || !meta.approvedSha().equals(wt.headSha())) {
            return new ActionResponse(
                    false, "Worktree commit must be READY and approved before promotion",
                    "NOT_APPROVED", wt.headSha(), false, List.of(), List.of());
        }
        String expected = a.s("expectedSha", "expectedHeadSha");
        if (expected != null && !expected.equals(meta.approvedSha())) {
            return new ActionResponse(
                    false, "Approved revision changed", "STALE_REVISION",
                    meta.approvedSha(), false, List.of(), List.of());
        }
        var live = e.getStatus(p, id, false, false, 0);
        if (!live.files().isEmpty()) {
            return new ActionResponse(
                    false, "Commit or stash live changes before promoting",
                    "LIVE_DIRTY", null, false, List.of(), List.of());
        }
        boolean cleanup = a.b("cleanup") && !mode.equals("switch");
        if (cleanup && wt.locked()) {
            throw new IllegalStateException("Unlock the worktree before cleanup");
        }

        // Re-validate and re-scan at promotion time (cannot promote invalid or secret-bearing commits).
        var validation = validateWorktree(p, t, meta);
        if (!validation.valid()) return validationFailureResponse(validation);

        var wts = e.listWorktrees(p);
        var metas = allMetas(p, wts, live.branch());
        if ("merge".equals(mode)) {
            var preview = trees.mergePreview(p, t, wts, metas);
            if (!preview.clean()) {
                return new ActionResponse(
                        false, "Merge preview detected conflicts", "MERGE_CONFLICT",
                        String.join(", ", preview.conflictPaths()), false, List.of(), preview.conflictPaths());
            }
        }

        String preLiveSha = live.headSha();
        String approvedSha = meta.approvedSha();
        if (preLiveSha != null && !preLiveSha.isBlank()) {
            String backupRef = "refs/git-studio/backups/" + now() + "-"
                    + preLiveSha.substring(0, Math.min(8, preLiveSha.length()));
            e.createBackupRef(p, backupRef, preLiveSha);
        }

        String message, detail = approvedSha;
        boolean liveMutated = false;
        try {
            switch (mode) {
                case "merge" -> {
                    detail = e.mergeBranch(p, approvedSha);
                    liveMutated = true;
                    message = "Merged approved commit " + approvedSha;
                }
                case "import" -> {
                    int count = 0;
                    for (var r : e.listWorktreeResources(p, t)) {
                        if (Set.of("MODIFIED", "ONLY_IN_WORKTREE").contains(r.liveComparison())) {
                            copy(p, t, r.relativePath());
                            count++;
                        }
                    }
                    liveMutated = true;
                    message = "Imported " + count + " resources";
                }
                case "switch" -> {
                    e.checkoutBranch(p, required(approvedSha));
                    liveMutated = true;
                    message = "Checked out " + approvedSha + " on live (detached HEAD). Linked worktree retained.";
                }
                default -> throw new IllegalArgumentException("Invalid promotion mode");
            }
            updateStatus(p, t, meta, "MERGED", null, false);
            if (cleanup) e.removeWorktree(p, t, false);
            guard.rescan(id);
            return new ActionResponse(true, message, "OK", detail, true, List.of(), List.of());
        } catch (MergeConflictException ex) {
            throw ex;
        } catch (Exception ex) {
            if (liveMutated && preLiveSha != null && !preLiveSha.isBlank()) {
                try {
                    e.resetHard(p, preLiveSha);
                } catch (Exception rbEx) {
                    LOG.error("Rollback resetHard failed for {} to {}: {}",
                            id, preLiveSha, rbEx.getClass().getSimpleName());
                }
                try {
                    guard.rescan(id);
                } catch (Exception scanEx) {
                    LOG.warn("Rollback rescan failed for {}: {}", id, scanEx.getClass().getSimpleName());
                }
                return new ActionResponse(
                        false,
                        "Promotion failed and rolled back to " + preLiveSha,
                        "PROMOTE_ROLLED_BACK",
                        preLiveSha,
                        false,
                        List.of(),
                        List.of());
            }
            throw ex;
        }
    }

    private Object perform(
            String action, String id, Path p, Args a, CallerContext caller, boolean agentOnly)
            throws Exception {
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
                && !Set.of("repo.init", "status", "graph", "branches", "worktrees",
                        "agent.worktrees", "conflicts.list", "rescan")
                        .contains(action))
            throw new IllegalArgumentException("Initialize repository first");
        String detail = null;
        switch (action) {
            case "agent.worktrees": {
                var status = e.getStatus(p, id, false, false, 0);
                var wts = e.listWorktrees(p);
                var metas = allMetas(p, wts, status.branch());
                List<AgentWorktreeInfo> agents = new ArrayList<>();
                for (var wt : wts) {
                    if (wt.main()) continue;
                    var meta = metas.get(Path.of(wt.path()).toAbsolutePath().normalize().toString());
                    if (agentOnly && !ownsWorktree(caller, meta)) continue;
                    agents.add(agentInfo(p, wt, status, wts, metas));
                }
                return agents;
            }
            case "agent.listFiles": {
                Path root = tree(p, a);
                ActionResponse denied = checkOwnership(caller, metadata(p, root, null), agentOnly);
                if (denied != null) return denied;
                return WorktreeFiles.list(root, a.s("prefix"), a.n("offset", 0), a.n("limit", WorktreeFiles.DEFAULT_PAGE_LIMIT));
            }
            case "agent.readFile": {
                Path root = tree(p, a);
                ActionResponse denied = checkOwnership(caller, metadata(p, root, null), agentOnly);
                if (denied != null) return denied;
                return WorktreeFiles.read(root, required(a.s("path")));
            }
            case "agent.writeFile":
            case "agent.deleteFile": {
                var wt = worktree(p, a);
                Path root = Path.of(wt.path());
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                ActionResponse expired = checkLease(meta, agentOnly);
                if (expired != null) return expired;
                ActionResponse stale = checkExpectedHeadSha(wt, a);
                if (stale != null) return stale;
                String path = required(a.s("path"));
                boolean allowDraft = action.equals("agent.writeFile")
                        && "WORKING".equals(meta.status())
                        && a.b("allowDraftInvalidJson");
                ActionResponse blocked = action.equals("agent.writeFile")
                        ? WorktreeFiles.write(root, path, a.raw("content"), agentOnly, allowDraft)
                        : WorktreeFiles.delete(root, path, agentOnly);
                if (blocked != null) return blocked;
                invalidateApproval(p, root);
                guard.notifyDesigners();
                break;
            }
            case "agent.validate": {
                Path root = tree(p, a);
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                return validateWorktree(p, root, meta);
            }
            case "agent.mergePreview": {
                Path root = tree(p, a);
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                var liveStatus = e.getStatus(p, id, false, false, 0);
                var wts = e.listWorktrees(p);
                var metas = allMetas(p, wts, liveStatus.branch());
                return trees.mergePreview(p, root, wts, metas);
            }
            case "agent.listPreviews": {
                var wt = worktree(p, a);
                Path root = Path.of(wt.path());
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                Path adminDir = trees.resolveWorktreeAdminDir(p, root);
                var captures = WorktreePreviewStore.list(adminDir, wt.headSha(), a.s("resourcePath", "path"));
                return new VisualPreviewResponse(id, wt.path(), wt.headSha(), captures);
            }
            case "agent.previewImage": {
                var wt = worktree(p, a);
                Path root = Path.of(wt.path());
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                String captureId = WorktreePreviewStore.validateCaptureId(required(a.s("id", "captureId")));
                String kind = WorktreePreviewStore.validateKind(required(a.s("kind")));
                Path adminDir = trees.resolveWorktreeAdminDir(p, root);
                byte[] img = WorktreePreviewStore.readImageBytes(adminDir, captureId, kind);
                if (img == null) {
                    return new ActionResponse(false, "Preview image not found", "NOT_FOUND",
                            captureId, false, List.of(), List.of());
                }
                return new VisualPreviewImageData(
                        captureId, kind, "image/png", Base64.getEncoder().encodeToString(img));
            }
            case "agent.uploadPreview": {
                var wt = worktree(p, a);
                Path root = Path.of(wt.path());
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                ActionResponse expired = checkLease(meta, agentOnly);
                if (expired != null) return expired;
                ActionResponse stale = checkExpectedHeadSha(wt, a);
                if (stale != null) return stale;
                Path adminDir = trees.resolveWorktreeAdminDir(p, root);
                String baseSha = Objects.requireNonNullElse(a.s("baseSha"), meta.baseSha());
                VisualPreviewCapture capture = WorktreePreviewStore.save(
                        adminDir,
                        required(a.s("resourcePath", "path")),
                        required(a.s("viewport")),
                        wt.headSha(),
                        baseSha,
                        a.s("renderer"),
                        caller.actor(),
                        a.raw("beforePngBase64"),
                        a.raw("afterPngBase64"),
                        a.raw("diffPngBase64"),
                        a.metrics("beforeMetrics"),
                        a.metrics("afterMetrics"),
                        a.rawStringList("consoleErrorSamples"),
                        a.raw("note"));
                detail = capture.id();
                guard.notifyDesigners();
                break;
            }
            case "agent.deletePreview": {
                var wt = worktree(p, a);
                Path root = Path.of(wt.path());
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                ActionResponse expired = checkLease(meta, agentOnly);
                if (expired != null) return expired;
                ActionResponse stale = checkExpectedHeadSha(wt, a);
                if (stale != null) return stale;
                Path adminDir = trees.resolveWorktreeAdminDir(p, root);
                String captureId = a.s("id", "captureId");
                boolean deleted = WorktreePreviewStore.delete(adminDir, captureId);
                detail = captureId;
                guard.notifyDesigners();
                return new ActionResponse(true,
                        deleted ? "Preview deleted" : "No previews deleted",
                        "OK", detail, false, List.of(), List.of());
            }
            case "agent.claim":
                return claim(p, id, a, caller);
            case "agent.renewLease": {
                Path root = tree(p, a);
                var meta = metadata(p, root, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                long newExpiry = now() + leaseTtlSeconds();
                trees.writeAgentMeta(p, root, new AgentWorktreeMeta(
                        meta.agentName(), meta.task(), meta.status(),
                        meta.createdEpochSeconds(), now(), meta.baseBranch(), meta.note(),
                        meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                        newExpiry,
                        meta.approvedSha(), meta.approvedBy(),
                        meta.approvedEpochSeconds(), meta.approvedBaseSha(),
                        meta.reservedResources() == null ? List.of() : meta.reservedResources()));
                detail = Long.toString(newExpiry);
                break;
            }
            case "agent.status": {
                Path t = tree(p, a);
                var meta = metadata(p, t, null);
                ActionResponse denied = checkOwnership(caller, meta, agentOnly);
                if (denied != null) return denied;
                String nextStatus = required(a.s("status"));
                if (agentOnly && "MERGED".equals(nextStatus)) {
                    return denied("RBAC_DENIED", "Agents cannot mark worktrees as MERGED");
                }
                boolean clearApp = "WORKING".equals(nextStatus) || "ABANDONED".equals(nextStatus);
                updateStatus(p, t, meta, nextStatus, a.s("note"), clearApp);
                guard.notifyDesigners();
                break;
            }
            case "agent.commit":
                return commitAgent(p, a, caller, agentOnly);
            case "agent.approve":
                return approveWorktree(p, id, a, caller);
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
                if ("MANUAL".equals(a.s("strategy"))) {
                    String manual = a.raw("content");
                    if (manual != null) {
                        var secrets = SecretContentScanner.scan(path, manual);
                        if (!secrets.isEmpty()) {
                            return WorktreeFiles.secretResponse(secrets, List.of(path));
                        }
                    }
                    // Strictly validate manual conflict resolutions; no allowInvalidJson bypass.
                    var invalid = WorktreeFiles.validateJson(path, manual);
                    if (invalid != null) return invalid;
                }
                detail = Integer.toString(e.resolveConflict(p, path, a.s("strategy"), a.raw("content")));
                break;
            }
            case "conflicts.complete": {
                var secretHit = scanStagedIndexForSecrets(p);
                if (secretHit != null) return secretHit;
                detail = e.completeMerge(p, msg, a.s("authorName"), a.s("authorEmail"));
                break;
            }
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
            case "diff": {
                Path wtPath = null;
                if (a.s("worktreePath") != null) {
                    wtPath = tree(p, a);
                    ActionResponse denied = checkOwnership(caller, metadata(p, wtPath, null), agentOnly);
                    if (denied != null) return denied;
                } else if (agentOnly) {
                    return denied("RBAC_DENIED", "Agents must specify an owned worktreePath for diffs");
                }
                String path = a.s("relativePath", "resourceRelativePath", "path");
                if (IgnitionResourceClassifier.sensitiveReason(path) != null)
                    throw new IllegalArgumentException("Sensitive content is unavailable");
                file(p, path);
                var diff = e.getDiff(p, id, path, a.b("staged"), sha, wtPath);
                return action.equals("diff.semantic")
                        ? SemanticIgnitionDiff.diff(diff.path(), diff.oldContent(), diff.newContent())
                        : diff;
            }
            case "stashes":
                return e.listStashes(p);
            case "remotes": {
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
            case "repo.init": {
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
            case "discard": {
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
                                    .filter(x -> IgnitionResourceClassifier.sensitiveReason(x) != null)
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
                    var secretHit = scanLivePathsForSecrets(p, paths);
                    if (secretHit != null) return secretHit;
                    e.stage(p, paths);
                    if (init) detail = e.commit(p, "Initial commit", false, null, null);
                }
                break;
            }
            case "commit": {
                var secretHit = scanStagedIndexForSecrets(p);
                if (secretHit != null) return secretHit;
                detail = e.commit(p, msg, a.b("amend"), a.s("authorName"), a.s("authorEmail"));
                break;
            }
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
            case "worktree.importResource": {
                if (!Boolean.getBoolean("gitstudio.allowLegacyPromoteModes")) {
                    return new ActionResponse(
                            false, "Legacy worktree.importResource is disabled by policy",
                            "PROMOTE_MODE_DISABLED", null, false, List.of(), List.of());
                }
                var liveStatus = e.getStatus(p, id, false, false, 0);
                if (liveStatus.headSha() != null && !liveStatus.headSha().isBlank()) {
                    String backupRef = "refs/git-studio/backups/" + now() + "-"
                            + liveStatus.headSha().substring(0, Math.min(8, liveStatus.headSha().length()));
                    e.createBackupRef(p, backupRef, liveStatus.headSha());
                }
                copy(p, tree(p, a), a.s("relativePath", "resourceRelativePath"));
                break;
            }
            case "stash.push":
                e.pushStash(p, msg, a.b("includeUntracked"));
                break;
            case "stash.pop":
                e.popStash(p, a.n("index", 0));
                break;
            case "stash.drop":
                e.dropStash(p, a.n("index", 0));
                break;
            case "remote.add": {
                String url = EngineSupport.url(required(a.s("url")));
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
            case "remote.push": {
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
                return denied("RBAC_DENIED", "Action is not permitted");
        }
        if (live) guard.rescan(id);
        return new ActionResponse(true, "OK", "OK", detail, live, List.of(), List.of());
    }
}
