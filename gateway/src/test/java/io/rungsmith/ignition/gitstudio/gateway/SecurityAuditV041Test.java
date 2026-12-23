package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import com.inductiveautomation.ignition.common.audit.AuditRecord;
import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.common.user.AuthenticatedUser;
import com.inductiveautomation.ignition.common.util.AuditStatus;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.rpc.GatewayGitStudioRpc;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;
import io.rungsmith.ignition.gitstudio.gateway.service.*;
import io.rungsmith.ignition.gitstudio.gateway.service.GitStudioService.CallerContext;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class SecurityAuditV041Test {
    @TempDir Path data;
    private Path project;
    private CredentialStore store;
    private final List<AuditRecord> audits = new ArrayList<>();
    private final AtomicBoolean failNextRescan = new AtomicBoolean();
    private IgnitionSafetyGuard guard;
    private GitStudioService service;
    private JGitEmbeddedEngine engine;

    private final CallerContext agentA =
            new CallerContext("agent-a", "10.0.0.10", ApplicationScope.GATEWAY, true, Set.of(), null, true);
    private final CallerContext agentB =
            new CallerContext("agent-b", "10.0.0.11", ApplicationScope.GATEWAY, true, Set.of(), null, true);
    private final CallerContext reviewer =
            new CallerContext("alice", "10.0.0.20", ApplicationScope.GATEWAY, false, Set.of("Reviewer"), null, true);
    private final CallerContext releaser =
            new CallerContext("bob", "10.0.0.21", ApplicationScope.GATEWAY, false, Set.of("Releaser"), null, true);
    private final CallerContext admin =
            new CallerContext("root", "10.0.0.22", ApplicationScope.GATEWAY, false, Set.of("Admin"), null, true);

    @BeforeEach
    void setup() throws Exception {
        audits.clear();
        failNextRescan.set(false);
        project = Files.createDirectories(data.resolve("projects/demo"));
        Files.writeString(project.resolve("project.json"), "{\"title\":\"Demo\",\"enabled\":true}");
        String viewDir = "com.inductiveautomation.perspective/views/Home";
        Files.createDirectories(project.resolve(viewDir));
        Files.writeString(project.resolve(viewDir + "/resource.json"),
                "{\"version\":1,\"scope\":\"G\",\"files\":[\"view.json\"]}");
        Files.writeString(project.resolve(viewDir + "/view.json"),
                "{\"root\":{\"type\":\"ia.container.flex\",\"children\":[]}}");
        engine = new JGitEmbeddedEngine();
        engine.initRepo(project, "main");
        engine.stage(project, List.of("project.json", viewDir + "/resource.json", viewDir + "/view.json"));
        engine.commit(project, "Initial commit", false, "Admin", "admin@local");
        store = new CredentialStore(null, data.resolve("local"));
        guard = new IgnitionSafetyGuard(null, List::of, () -> false, id -> {
            if (failNextRescan.getAndSet(false)) throw new RuntimeException("Simulated rescan failure");
        }, audits::add);
        service = new GitStudioService(data, engine, store, guard);
    }

    @AfterEach
    void clearProps() {
        for (String key : List.of(
                "gitstudio.adminRoles", "gitstudio.releaserRoles", "gitstudio.reviewerRoles",
                "gitstudio.adminActors", "gitstudio.releaserActors", "gitstudio.reviewerActors",
                "gitstudio.agentActors", "gitstudio.promoteActors", "gitstudio.allowApiTokenPrivileged",
                "gitstudio.blockApiTokenPromote", "gitstudio.allowAgentGatewayData",
                "gitstudio.agentAllowedRepos", "gitstudio.requireIndependentReviewer",
                "gitstudio.worktreeLeaseSeconds", "gitstudio.maxWorktreesPerRepo",
                "gitstudio.allowLegacyPromoteModes", "gitstudio.allowLocalFileRemotes",
                "gitstudio.allowInsecureHttp", "gitstudio.allowPrivateRemotes",
                "gitstudio.allowedRemoteHosts")) {
            System.clearProperty(key);
        }
    }

    private JsonObject obj(String repoId) {
        JsonObject o = new JsonObject();
        if (repoId != null) o.addProperty("repoId", repoId);
        return o;
    }

    private ActionResponse execAction(String action, JsonObject args, CallerContext caller) throws Exception {
        return (ActionResponse) service.execute(action, args, caller);
    }

    private AgentClaimResponse claim(CallerContext caller, String agentName, String task, List<String> reserved)
            throws Exception {
        JsonObject args = obj("project:demo");
        args.addProperty("agentName", agentName);
        args.addProperty("task", task);
        if (reserved != null) {
            JsonArray arr = new JsonArray();
            reserved.forEach(arr::add);
            args.add("reservedResources", arr);
        }
        return (AgentClaimResponse) service.execute("agent.claim", args, caller);
    }

    @Test
    void p0_1_agentDeniedOnAllLiveAndAdminActionsAndUnknownAction() throws Exception {
        // Every non-agent action is hard-denied even with force=true
        List<String> forbidden = List.of(
                "agent.promote", "agent.approve", "branch.create", "branch.checkout",
                "branch.delete", "branch.merge", "commit", "stage", "unstage", "discard",
                "commit.cherryPick", "commit.revert", "commit.restoreFile", "tag.create",
                "worktree.add", "worktree.remove", "worktree.lock", "worktree.unlock",
                "worktree.prune", "worktree.importResource", "stash.push", "stash.pop",
                "stash.drop", "conflicts.resolve", "conflicts.complete", "conflicts.abort",
                "remote.add", "remote.remove", "remote.fetch", "remote.pull", "remote.push",
                "ssh.list", "ssh.generate", "ssh.import", "ssh.delete",
                "ssh.knownHosts.list", "ssh.knownHosts.add", "ssh.knownHosts.remove",
                "repo.init", "rescan", "status", "graph", "branches", "worktrees",
                "stashes", "remotes", "conflicts.list", "pr.link");
        for (String act : forbidden) {
            JsonObject args = obj("project:demo");
            args.addProperty("force", true);
            args.addProperty("forceSensitive", true);
            var res = execAction(act, args, agentA);
            assertEquals("RBAC_DENIED", res.code(), "Expected RBAC_DENIED for " + act);
        }
        // Unknown / unmapped action denied by default
        assertEquals("RBAC_DENIED", execAction("evil.unmappedAction", obj("project:demo"), admin).code());
        // Startup version comparison
        assertTrue(GitStudioGatewayHook.isBelowMinimumVersion("8.3.6", "8.3.11"));
        assertTrue(GitStudioGatewayHook.isBelowMinimumVersion("8.3.10", "8.3.11"));
        assertFalse(GitStudioGatewayHook.isBelowMinimumVersion("8.3.11", "8.3.11"));
        assertFalse(GitStudioGatewayHook.isBelowMinimumVersion("8.3.12", "8.3.11"));
        assertFalse(GitStudioGatewayHook.isBelowMinimumVersion("8.4.0", "8.3.11"));
    }

    @Test
    void p0_2_designerRpcFailClosedAndExtractsRealIdentity() throws Exception {
        // Null session -> denied
        var nullRpc = new GatewayGitStudioRpc(service, () -> null, () -> "demo");
        var resNull = GitJson.fromJson(nullRpc.dispatch("status", "{\"repoId\":\"project:demo\"}"), ActionResponse.class);
        assertEquals("RBAC_DENIED", resNull.code());
        assertEquals(AuditStatus.BAD_SECURITY_CHECKS_FAILED.getRawValue(), audits.get(audits.size() - 1).getStatusCode());

        // Invalid session -> denied
        var invalidRpc = new GatewayGitStudioRpc(
                service, () -> TestSessions.designer("alice", "demo", "1.2.3.4", false), () -> "demo");
        assertEquals("RBAC_DENIED", GitJson.fromJson(
                invalidRpc.dispatch("status", "{\"repoId\":\"project:demo\"}"), ActionResponse.class).code());

        // Non-Designer scope -> denied
        var nonDesignerRpc = new GatewayGitStudioRpc(
                service,
                () -> TestSessions.withUser("alice", null, "demo", "1.2.3.4", true, ApplicationScope.CLIENT),
                () -> "demo");
        assertEquals("RBAC_DENIED", GitJson.fromJson(
                nonDesignerRpc.dispatch("status", "{\"repoId\":\"project:demo\"}"), ActionResponse.class).code());

        // Blank username -> denied
        var blankRpc = new GatewayGitStudioRpc(
                service, () -> TestSessions.designer("  ", "demo", "1.2.3.4", true), () -> "demo");
        assertEquals("RBAC_DENIED", GitJson.fromJson(
                blankRpc.dispatch("status", "{\"repoId\":\"project:demo\"}"), ActionResponse.class).code());

        // Valid session extracts username, roles from AuthenticatedUser, and host
        System.setProperty("gitstudio.reviewerRoles", "PlantReviewer");
        AuthenticatedUser authUser = (AuthenticatedUser) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{AuthenticatedUser.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUsername" -> "maria";
                    case "getRoles" -> List.of("PlantReviewer");
                    default -> null;
                });
        var validRpc = new GatewayGitStudioRpc(
                service,
                () -> TestSessions.withUser(null, authUser, "demo", "10.9.8.7", true, ApplicationScope.DESIGNER),
                () -> "demo");
        var status = GitJson.fromJson(validRpc.dispatch("status", "{\"repoId\":\"project:demo\"}"), StatusResponse.class);
        assertEquals("project:demo", status.repoId());
        // PlantReviewer is NOT allowed to rescan (requires RELEASER/ADMIN)
        var denied = GitJson.fromJson(validRpc.dispatch("rescan", "{\"repoId\":\"project:demo\"}"), ActionResponse.class);
        assertEquals("RBAC_DENIED", denied.code());
        assertEquals("maria", audits.get(audits.size() - 1).getActor());
        assertEquals("10.9.8.7", audits.get(audits.size() - 1).getActorHost());
    }

    @Test
    void p0_3_explicitRepoIdOwnershipLeaseReservationAndOptimisticConcurrency() throws Exception {
        // Missing repoId rejected
        assertThrows(IllegalArgumentException.class, () -> service.execute("agent.worktrees", new JsonObject(), agentA));
        assertThrows(IllegalArgumentException.class, () -> service.execute("status", new JsonObject(), admin));

        // AGENT blocked from gateway-data by default
        assertEquals("RBAC_DENIED", execAction("agent.claim", obj("gateway-data"), agentA).code());
        var overview = (OverviewResponse) service.execute("overview", new JsonObject(), agentA);
        assertTrue(overview.repos().stream().noneMatch(r -> r.id().equals("gateway-data")));
        var manifest = (AgentManifestResponse) service.execute("agent.manifest", new JsonObject(), agentA);
        assertEquals("0.4.1", manifest.moduleVersion());
        assertFalse(manifest.repoIds().contains("gateway-data"));

        // Claim worktree A with reserved resource
        var claimA = claim(agentA, "agentA", "Banner work",
                List.of("com.inductiveautomation.perspective/views/Home"));
        assertTrue(claimA.ok(), claimA.message());
        String wtA = claimA.worktree().worktree().path();
        String shaA = claimA.worktree().worktree().headSha();
        assertEquals("agent-a", claimA.worktree().meta().ownerPrincipal());
        assertNotNull(claimA.worktree().meta().worktreeId());
        assertNotNull(claimA.worktree().meta().leaseExpiresEpochSeconds());

        // Overlapping resource reservation rejected with RESOURCE_RESERVED
        JsonObject overlapArgs = obj("project:demo");
        overlapArgs.addProperty("agentName", "agentB");
        overlapArgs.addProperty("task", "Also Home");
        var overlapArr = new JsonArray();
        overlapArr.add("com.inductiveautomation.perspective/views/Home/view.json");
        overlapArgs.add("reservedResources", overlapArr);
        var overlap = execAction("agent.claim", overlapArgs, agentB);
        assertEquals("RESOURCE_RESERVED", overlap.code());

        // Agent B cannot see or touch Agent A's worktree
        var listB = (List<?>) service.execute("agent.worktrees", obj("project:demo"), agentB);
        assertTrue(listB.isEmpty());
        for (String act : List.of("agent.listFiles", "agent.readFile", "agent.writeFile", "agent.deleteFile",
                "agent.validate", "agent.commit", "agent.status", "agent.renewLease", "agent.mergePreview",
                "diff", "diff.semantic")) {
            JsonObject args = obj("project:demo");
            args.addProperty("worktreePath", wtA);
            args.addProperty("path", "ignition/script-python/demo/code.py");
            args.addProperty("content", "print(1)\n");
            args.addProperty("message", "hijack");
            args.addProperty("status", "READY");
            assertEquals("WORKTREE_OWNERSHIP_DENIED", execAction(act, args, agentB).code(), act);
        }

        // AGENT cannot set status to MERGED
        JsonObject statusArgs = obj("project:demo");
        statusArgs.addProperty("worktreePath", wtA);
        statusArgs.addProperty("status", "MERGED");
        assertEquals("RBAC_DENIED", execAction("agent.status", statusArgs, agentA).code());

        // AGENT cannot diff without worktreePath
        JsonObject liveDiff = obj("project:demo");
        liveDiff.addProperty("path", "project.json");
        assertEquals("RBAC_DENIED", execAction("diff", liveDiff, agentA).code());

        // Stale expectedHeadSha rejected
        JsonObject staleWrite = obj("project:demo");
        staleWrite.addProperty("worktreePath", wtA);
        staleWrite.addProperty("path", "ignition/script-python/demo/code.py");
        staleWrite.addProperty("content", "x = 1\n");
        staleWrite.addProperty("expectedHeadSha", "0000000000000000000000000000000000000000");
        assertEquals("STALE_REVISION", execAction("agent.writeFile", staleWrite, agentA).code());

        // Valid write with matching expectedHeadSha succeeds
        staleWrite.addProperty("expectedHeadSha", shaA);
        assertTrue(execAction("agent.writeFile", staleWrite, agentA).ok());

        // Simulate expired lease
        var trees = new PureJavaWorktreeManager();
        var meta = trees.readAgentMeta(project, Path.of(wtA));
        trees.writeAgentMeta(project, Path.of(wtA), new AgentWorktreeMeta(
                meta.agentName(), meta.task(), meta.status(), meta.createdEpochSeconds(), meta.updatedEpochSeconds(),
                meta.baseBranch(), meta.note(), meta.ownerPrincipal(), meta.worktreeId(), meta.baseSha(),
                1L, null, null, null, null, meta.reservedResources()));
        JsonObject writeExpired = obj("project:demo");
        writeExpired.addProperty("worktreePath", wtA);
        writeExpired.addProperty("path", "ignition/script-python/demo/code.py");
        writeExpired.addProperty("content", "x = 2\n");
        assertEquals("LEASE_EXPIRED", execAction("agent.writeFile", writeExpired, agentA).code());

        // Renew lease restores editing
        JsonObject renew = obj("project:demo");
        renew.addProperty("worktreePath", wtA);
        assertTrue(execAction("agent.renewLease", renew, agentA).ok());
        assertTrue(execAction("agent.writeFile", writeExpired, agentA).ok());
    }

    @Test
    void p0_4_shaBoundApprovalRollbackAndLegacyModeDisabled() throws Exception {
        System.setProperty("gitstudio.adminRoles", "Admin");
        System.setProperty("gitstudio.reviewerRoles", "Reviewer");
        System.setProperty("gitstudio.releaserRoles", "Releaser");
        System.setProperty("gitstudio.requireIndependentReviewer", "true");

        String preLiveSha = engine.getStatus(project, "project:demo", false, false, 0).headSha();
        var claim = claim(agentA, "agentA", "Add helper script", null);
        String wt = claim.worktree().worktree().path();

        JsonObject write = obj("project:demo");
        write.addProperty("worktreePath", wt);
        write.addProperty("path", "ignition/script-python/util/code.py");
        write.addProperty("content", "def ok():\n    return 42\n");
        assertTrue(execAction("agent.writeFile", write, agentA).ok());

        JsonObject commit = obj("project:demo");
        commit.addProperty("worktreePath", wt);
        commit.addProperty("message", "Add util.ok");
        commit.addProperty("markReady", true);
        var committed = execAction("agent.commit", commit, agentA);
        assertTrue(committed.ok(), committed.message());
        String approvedSha = committed.detail();

        // Legacy promote modes rejected by default
        JsonObject importMode = obj("project:demo");
        importMode.addProperty("worktreePath", wt);
        importMode.addProperty("mode", "import");
        assertEquals("PROMOTE_MODE_DISABLED", execAction("agent.promote", importMode, releaser).code());
        importMode.addProperty("mode", "switch");
        assertEquals("PROMOTE_MODE_DISABLED", execAction("agent.promote", importMode, releaser).code());

        // Promote without approval fails
        JsonObject promote = obj("project:demo");
        promote.addProperty("worktreePath", wt);
        promote.addProperty("mode", "merge");
        assertEquals("NOT_APPROVED", execAction("agent.promote", promote, releaser).code());

        // Self-approval blocked when requireIndependentReviewer=true
        var selfClaim = claim(reviewer, "alice", "Self work", null);
        String selfWt = selfClaim.worktree().worktree().path();
        JsonObject selfWrite = obj("project:demo");
        selfWrite.addProperty("worktreePath", selfWt);
        selfWrite.addProperty("path", "ignition/script-python/self/code.py");
        selfWrite.addProperty("content", "x = 1\n");
        assertTrue(execAction("agent.writeFile", selfWrite, reviewer).ok());
        JsonObject selfCommit = obj("project:demo");
        selfCommit.addProperty("worktreePath", selfWt);
        selfCommit.addProperty("message", "self");
        selfCommit.addProperty("markReady", true);
        assertTrue(execAction("agent.commit", selfCommit, reviewer).ok());
        JsonObject selfApprove = obj("project:demo");
        selfApprove.addProperty("worktreePath", selfWt);
        assertEquals("SELF_APPROVAL_DENIED", execAction("agent.approve", selfApprove, reviewer).code());

        // Reviewer approves agentA's commit
        JsonObject approve = obj("project:demo");
        approve.addProperty("worktreePath", wt);
        approve.addProperty("expectedSha", approvedSha);
        assertTrue(execAction("agent.approve", approve, reviewer).ok());

        // Editing invalidates approval immediately!
        write.addProperty("content", "def ok():\n    return 99\n");
        assertTrue(execAction("agent.writeFile", write, agentA).ok());
        commit.addProperty("message", "Change after approval");
        var secondCommit = execAction("agent.commit", commit, agentA);
        assertTrue(secondCommit.ok());
        assertEquals("NOT_APPROVED", execAction("agent.promote", promote, releaser).code());

        // Re-approve new commit
        approve.addProperty("expectedSha", secondCommit.detail());
        assertTrue(execAction("agent.approve", approve, reviewer).ok());

        // Simulate rescan failure -> compensating rollback to preLiveSha!
        failNextRescan.set(true);
        var rolledBack = execAction("agent.promote", promote, releaser);
        assertFalse(rolledBack.ok());
        assertEquals("PROMOTE_ROLLED_BACK", rolledBack.code());
        assertEquals(preLiveSha, rolledBack.detail());
        assertEquals(preLiveSha, engine.getStatus(project, "project:demo", false, false, 0).headSha());
        assertFalse(Files.exists(project.resolve("ignition/script-python/util/code.py")));

        // Backup ref was created
        try (var git = org.eclipse.jgit.api.Git.open(project.toFile())) {
            var backups = git.getRepository().getRefDatabase().getRefsByPrefix("refs/git-studio/backups/");
            assertFalse(backups.isEmpty());
        }
    }

    @Test
    void p0_5_p0_6_strictValidationSecretScannerAndPathAllowlist() throws Exception {
        var claim = claim(agentA, "agentA", "Validation checks", null);
        String wt = claim.worktree().worktree().path();

        // Non-Ignition path rejected for AGENT
        JsonObject nonIgn = obj("project:demo");
        nonIgn.addProperty("worktreePath", wt);
        nonIgn.addProperty("path", "random/notes.txt");
        nonIgn.addProperty("content", "hello");
        assertEquals("PATH_NOT_ALLOWED", execAction("agent.writeFile", nonIgn, agentA).code());

        // Invalid Perspective view.json rejected
        JsonObject badView = obj("project:demo");
        badView.addProperty("worktreePath", wt);
        badView.addProperty("path", "com.inductiveautomation.perspective/views/Bad/view.json");
        badView.addProperty("content", "{\"root\":{}}");
        assertEquals("VALIDATION_FAILED", execAction("agent.writeFile", badView, agentA).code());

        // Invalid resource.json rejected
        JsonObject badRes = obj("project:demo");
        badRes.addProperty("worktreePath", wt);
        badRes.addProperty("path", "com.inductiveautomation.perspective/views/Bad/resource.json");
        badRes.addProperty("content", "{\"scope\":\"G\",\"version\":1,\"files\":[\"missing.json\"]}");
        assertEquals("VALIDATION_FAILED", execAction("agent.writeFile", badRes, agentA).code());

        // Invalid tags.json rejected
        JsonObject badTags = obj("project:demo");
        badTags.addProperty("worktreePath", wt);
        badTags.addProperty("path", "tags.json");
        badTags.addProperty("content", "{\"tags\":[{\"name\":\"U1\",\"tagType\":\"UdtInstance\"}]}");
        assertEquals("VALIDATION_FAILED", execAction("agent.writeFile", badTags, agentA).code());

        // Secret content rejected and NEVER echoed in message/detail!
        String fakeToken = "ghp_1234567890abcdefghij1234567890";
        JsonObject secretWrite = obj("project:demo");
        secretWrite.addProperty("worktreePath", wt);
        secretWrite.addProperty("path", "ignition/script-python/sec/code.py");
        secretWrite.addProperty("content", "TOKEN = \"" + fakeToken + "\"\n");
        secretWrite.addProperty("allowDraftInvalidJson", true);
        var secretRes = execAction("agent.writeFile", secretWrite, agentA);
        assertEquals("SECRET_DETECTED", secretRes.code());
        assertFalse(secretRes.message().contains(fakeToken));
        assertFalse(String.valueOf(secretRes.detail()).contains(fakeToken));

        // Direct filesystem secret commit is also blocked on agent.commit and cannot be forced!
        Path secFile = Path.of(wt, "ignition/script-python/sec/code.py");
        Files.createDirectories(secFile.getParent());
        Files.writeString(secFile, "password = \"SuperSecretPass123!\"\n");
        JsonObject commit = obj("project:demo");
        commit.addProperty("worktreePath", wt);
        commit.addProperty("message", "sneak secret");
        commit.addProperty("force", true);
        commit.addProperty("forceSensitive", true);
        var commitRes = execAction("agent.commit", commit, agentA);
        assertEquals("SECRET_DETECTED", commitRes.code());
        assertFalse(commitRes.message().contains("SuperSecretPass123!"));
    }

    @Test
    void p1_2_offLiveMergePreviewDetectsConflictsAndSiblingOverlaps() throws Exception {
        String viewPath = "com.inductiveautomation.perspective/views/Home/view.json";
        var c1 = claim(agentA, "agentA", "Edit A", null);
        var c2 = claim(agentB, "agentB", "Edit B", null);
        String wtA = c1.worktree().worktree().path();
        String wtB = c2.worktree().worktree().path();

        // Both worktrees modify Home/view.json
        Files.writeString(Path.of(wtA, viewPath), "{\"root\":{\"type\":\"ia.container.coord\",\"children\":[]}}");
        Files.writeString(Path.of(wtB, viewPath), "{\"root\":{\"type\":\"ia.container.breakpt\",\"children\":[]}}");
        JsonObject commitA = obj("project:demo");
        commitA.addProperty("worktreePath", wtA);
        commitA.addProperty("message", "A");
        commitA.addProperty("markReady", true);
        assertTrue(execAction("agent.commit", commitA, agentA).ok());

        // Check sibling overlap BEFORE live changes
        JsonObject previewArgs = obj("project:demo");
        previewArgs.addProperty("worktreePath", wtA);
        var preview = (MergePreviewResult) service.execute("agent.mergePreview", previewArgs, agentA);
        assertTrue(preview.clean());
        assertFalse(preview.siblingOverlaps().isEmpty());

        // Live advances on the same file
        String liveBefore = engine.getStatus(project, "project:demo", false, false, 0).headSha();
        Files.writeString(project.resolve(viewPath), "{\"root\":{\"type\":\"ia.container.tab\",\"children\":[]}}");
        engine.stage(project, List.of(viewPath));
        engine.commit(project, "Live edit", false, "Admin", "admin@local");
        String liveAfter = engine.getStatus(project, "project:demo", false, false, 0).headSha();
        assertNotEquals(liveBefore, liveAfter);

        // Off-live merge preview detects conflict without modifying live working tree!
        var conflictPreview = (MergePreviewResult) service.execute("agent.mergePreview", previewArgs, agentA);
        assertFalse(conflictPreview.clean());
        assertTrue(conflictPreview.conflictPaths().contains(viewPath));
        assertTrue(Files.readString(project.resolve(viewPath)).contains("ia.container.tab"));
        assertTrue(engine.getStatus(project, "project:demo", false, false, 0).files().isEmpty());
    }

    @Test
    void p1_3_knownHostsAndSsrfValidation() throws Exception {
        // Known hosts add/list/remove validation
        String validKey = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
        JsonObject add = new JsonObject();
        add.addProperty("host", "github.com");
        add.addProperty("keyType", "ssh-ed25519");
        add.addProperty("keyBase64", validKey);
        var entry = (KnownHostEntry) service.execute("ssh.knownHosts.add", add, admin);
        assertEquals("github.com", entry.host());
        assertTrue(entry.fingerprint().startsWith("SHA256:"));
        assertEquals(1, ((List<?>) service.execute("ssh.knownHosts.list", new JsonObject(), admin)).size());

        // Invalid host / key type rejected
        add.addProperty("host", "bad host\n");
        assertThrows(IllegalArgumentException.class, () -> service.execute("ssh.knownHosts.add", add, admin));
        add.addProperty("host", "github.com");
        add.addProperty("keyType", "ssh-dss");
        assertThrows(IllegalArgumentException.class, () -> service.execute("ssh.knownHosts.add", add, admin));

        // Remove works
        JsonObject rem = new JsonObject();
        rem.addProperty("host", "github.com");
        assertTrue(execAction("ssh.knownHosts.remove", rem, admin).ok());
        assertEquals(0, ((List<?>) service.execute("ssh.knownHosts.list", new JsonObject(), admin)).size());

        // SSRF & protocol restrictions
        for (String badUrl : List.of(
                "http://example.org/repo.git",
                "file:///tmp/repo.git",
                "git://github.com/org/repo.git",
                "ext::sh -c id",
                "https://127.0.0.1/repo.git",
                "https://169.254.169.254/latest/meta-data",
                "https://10.0.0.1/repo.git",
                "https://192.168.1.1/repo.git",
                "https://localhost/repo.git",
                "ssh://git@[::1]/repo.git")) {
            assertThrows(IllegalArgumentException.class, () -> EngineSupport.url(badUrl), badUrl);
        }
        assertEquals("https://github.com/org/repo.git", EngineSupport.url("https://github.com/org/repo.git"));
    }

    @Test
    void p1_4_worktreeFileListingPagination() throws Exception {
        var claim = claim(agentA, "agentA", "Pagination test", null);
        Path wt = Path.of(claim.worktree().worktree().path());
        Path scriptsDir = wt.resolve("ignition/script-python/many");
        Files.createDirectories(scriptsDir);
        for (int i = 0; i < 10; i++) {
            Files.writeString(scriptsDir.resolve("m" + i + ".py"), "x = " + i + "\n");
        }
        JsonObject args = obj("project:demo");
        args.addProperty("worktreePath", wt.toString());
        args.addProperty("prefix", "ignition/script-python/many/");
        args.addProperty("offset", 2);
        args.addProperty("limit", 3);
        var page = (WorktreeFilePage) service.execute("agent.listFiles", args, agentA);
        assertEquals(10, page.total());
        assertEquals(2, page.offset());
        assertEquals(3, page.limit());
        assertEquals(3, page.files().size());
        assertTrue(page.truncated());
        assertEquals("ignition/script-python/many/m2.py", page.files().get(0).path());
    }

    @Test
    void p1_installInfoVersionDetectionAndMinimumCheck() throws Exception {
        Path libDir = data.resolve("fake-lib");
        Files.createDirectories(libDir);
        assertNull(io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook.readVersionFromInstallInfo(libDir));

        Files.writeString(libDir.resolve("install-info.txt"), "#commissioning\ngateway.version=8.3.6\narch=64\n");
        String detected = io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook.readVersionFromInstallInfo(libDir);
        assertEquals("8.3.6", detected);
        assertTrue(io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook.isBelowMinimumVersion(detected, "8.3.11"));
        assertFalse(io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook.isBelowMinimumVersion("8.3.11", "8.3.11"));
        assertFalse(io.rungsmith.ignition.gitstudio.gateway.GitStudioGatewayHook.isBelowMinimumVersion("8.4.0", "8.3.11"));
    }
}
