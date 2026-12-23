package io.rungsmith.ignition.gitstudio.designer;

import com.inductiveautomation.ignition.common.gson.JsonObject;
import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.GitStudioRpc;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.ActionResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentClaimResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentManifestResponse;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.AgentWorktreeInfo;
import io.rungsmith.ignition.gitstudio.designer.client.GitStudioException;
import io.rungsmith.ignition.gitstudio.designer.client.RpcGitStudioClient;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RpcGitStudioClientTest {

    /** Captures every dispatched action with its payload and answers with a configurable reply. */
    private static final class FakeRpc implements GitStudioRpc {
        final List<String> actions = new ArrayList<>();
        final Map<String, JsonObject> payloads = new LinkedHashMap<>();
        String reply = "{\"ok\":true,\"message\":\"done\",\"code\":\"OK\"}";

        @Override
        public String dispatch(String action, String payloadJson) {
            actions.add(action);
            payloads.put(action, GitJson.gson().fromJson(payloadJson, JsonObject.class));
            return reply;
        }
    }

    @Test
    void everyWriteUsesTheGatewayActionNameAndPayloadKeys() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        String r = "repo";

        c.initRepo(r, "main", true, true);
        c.stage(r, List.of("a.json"), false, true);
        c.unstage(r, List.of("a.json"), false);
        c.discard(r, List.of("a.json"), true);
        c.commit(r, "msg", true, "Ann", "ann@example.com");
        c.createBranch(r, "feat", "main", true, false);
        c.checkoutBranch(r, "feat", false);
        c.deleteBranch(r, "feat", true);
        c.mergeBranch(r, "feat", true, false);
        c.cherryPick(r, "abc", false);
        c.revertCommit(r, "abc", false);
        c.createTag(r, "v1", "abc", "note");
        c.addWorktree(r, "wt", "feat", "main", true);
        c.removeWorktree(r, "/wt", true);
        c.lockWorktree(r, "/wt", "busy");
        c.unlockWorktree(r, "/wt");
        c.pruneWorktrees(r);
        c.importWorktreeResource(r, "/wt", "views/a", true);
        c.pushStash(r, "wip", true, true);
        c.popStash(r, 0, false);
        c.dropStash(r, 1);
        c.addRemote(r, "origin", "https://x/y.git", "user", "secret");
        c.removeRemote(r, "origin");
        c.fetch(r, "origin");
        c.pull(r, "origin", "main", false);
        c.push(r, "origin", "main", true, false);
        c.rescan(r);

        assertEquals(List.of(
            "repo.init", "stage", "unstage", "discard", "commit", "branch.create", "branch.checkout",
            "branch.delete", "branch.merge", "commit.cherryPick", "commit.revert", "tag.create", "worktree.add",
            "worktree.remove", "worktree.lock", "worktree.unlock", "worktree.prune", "worktree.importResource",
            "stash.push", "stash.pop", "stash.drop", "remote.add", "remote.remove", "remote.fetch", "remote.pull",
            "remote.push", "rescan"), rpc.actions);

        assertEquals("main", rpc.payloads.get("repo.init").get("defaultBranch").getAsString());
        assertTrue(rpc.payloads.get("stage").get("forceSensitive").getAsBoolean());
        assertEquals("a.json", rpc.payloads.get("stage").getAsJsonArray("paths").get(0).getAsString());
        assertTrue(rpc.payloads.get("commit").get("amend").getAsBoolean());
        assertEquals("ann@example.com", rpc.payloads.get("commit").get("authorEmail").getAsString());
        assertEquals("/wt", rpc.payloads.get("worktree.remove").get("worktreePath").getAsString());
        assertEquals("views/a", rpc.payloads.get("worktree.importResource").get("relativePath").getAsString());
        assertTrue(rpc.payloads.get("worktree.importResource").get("forceActiveDesigners").getAsBoolean());
        assertEquals("origin", rpc.payloads.get("remote.add").get("remote").getAsString());
        assertEquals("secret", rpc.payloads.get("remote.add").get("token").getAsString());
        assertTrue(rpc.payloads.get("remote.push").get("setUpstream").getAsBoolean());
        assertEquals(1, rpc.payloads.get("stash.drop").get("index").getAsInt());
        assertEquals("repo", rpc.payloads.get("rescan").get("repoId").getAsString());
    }

    @Test
    void readsUseExpectedActionsAndDecodeLists() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);

        rpc.reply = "[]";
        assertTrue(c.branches("r").isEmpty());
        assertTrue(c.worktrees("r").isEmpty());
        assertTrue(c.worktreeResources("r", "/wt").isEmpty());
        assertTrue(c.stashes("r").isEmpty());
        assertTrue(c.remotes("r").isEmpty());
        assertEquals(List.of("branches", "worktrees", "worktree.resources", "stashes", "remotes"), rpc.actions);
        assertEquals("/wt", rpc.payloads.get("worktree.resources").get("worktreePath").getAsString());

        rpc.actions.clear();
        rpc.reply = "{\"ok\":true,\"code\":\"OK\"}";
        // Object-shaped reads must not throw on ok=true responses that happen to look like ActionResponse.
        rpc.reply = "{\"repoId\":\"r\",\"commits\":[]}";
        c.graph("r", 50, " ", "search");
        assertEquals("graph", rpc.actions.get(0));
        JsonObject graph = rpc.payloads.get("graph");
        assertEquals(50, graph.get("limit").getAsInt());
        assertFalse(graph.has("branch"), "blank branch must be omitted");
        assertEquals("search", graph.get("search").getAsString());
    }

    @Test
    void readFailureResponseBecomesException() {
        FakeRpc rpc = new FakeRpc();
        rpc.reply = "{\"ok\":false,\"message\":\"boom\",\"code\":\"ERROR\"}";
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        GitStudioException ex = assertThrows(GitStudioException.class, () -> c.branches("r"));
        assertEquals("boom", ex.getMessage());
        assertEquals("ERROR", ex.code());
    }

    @Test
    void writeFailuresAreReturnedNotThrown() {
        RpcGitStudioClient c = new RpcGitStudioClient(() -> (a, p) -> {
            throw new IllegalStateException("gateway down");
        });
        assertThrows(IllegalStateException.class, () -> c.branches("r"));

        FakeRpc rpc = new FakeRpc();
        rpc.reply = "not json";
        ActionResponse resp = new RpcGitStudioClient(() -> rpc).commit("r", "m", false, null, null);
        assertFalse(resp.ok());
        assertEquals("ERROR", resp.code());

        rpc.reply = "{\"ok\":false,\"message\":\"designers\",\"code\":\"WARNING_DESIGNERS_CONNECTED\","
            + "\"activeDesigners\":[{\"sessionId\":\"s\",\"username\":\"ann\"}]}";
        ActionResponse warn = new RpcGitStudioClient(() -> rpc).checkoutBranch("r", "b", false);
        assertEquals("WARNING_DESIGNERS_CONNECTED", warn.code());
        assertEquals("ann", warn.activeDesigners().get(0).username());
    }

    @Test
    void agentActionsUseTheExactGatewayContracts() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        String r = "project:Demo";

        rpc.reply = "{\"moduleVersion\":\"0.2.0\",\"apiBasePath\":\"/system/webdev/git-studio/api\","
            + "\"authHeader\":\"X-Git-Studio-Token\",\"worktreesBaseDir\":\"/wt\",\"repoIds\":[\"gateway-data\"],"
            + "\"endpoints\":[\"GET /agent/manifest\"],\"quickStartGuide\":\"claim, edit, commit, mark READY\"}";
        AgentManifestResponse manifest = c.agentManifest();
        assertEquals("0.2.0", manifest.moduleVersion());
        assertEquals(List.of("gateway-data"), manifest.repoIds());
        assertFalse(rpc.payloads.get("agent.manifest").has("repoId"), "manifest takes no repoId");

        rpc.reply = "[{\"worktree\":{\"name\":\"agent-claude\",\"path\":\"/wt/a\",\"branch\":\"agent/claude/x\",\"dirtyCount\":0},"
            + "\"meta\":{\"agentName\":\"claude\",\"task\":\"Alarm Banner\",\"status\":\"READY\"},\"aheadOfBase\":2,"
            + "\"changedResources\":[{\"key\":\"view:A\",\"displayName\":\"A\",\"liveComparison\":\"MODIFIED\"}],"
            + "\"hasConflictsWithLive\":false}]";
        List<AgentWorktreeInfo> worktrees = c.agentWorktrees(r);
        assertEquals(1, worktrees.size());
        assertEquals("claude", worktrees.get(0).meta().agentName());
        assertEquals(2, worktrees.get(0).aheadOfBase());
        assertEquals("MODIFIED", worktrees.get(0).changedResources().get(0).liveComparison());
        assertEquals(r, rpc.payloads.get("agent.worktrees").get("repoId").getAsString());

        rpc.reply = "{\"ok\":true,\"message\":\"Claimed\",\"code\":\"OK\",\"worktree\":{\"worktree\":{\"name\":\"n\",\"path\":\"/wt/n\"},"
            + "\"meta\":{\"agentName\":\"codex\",\"task\":\"T\",\"status\":\"WORKING\"}}}";
        AgentClaimResponse claim = c.claimAgentWorktree(r, "codex", "T", " ", null, "main");
        assertTrue(claim.ok());
        assertEquals("/wt/n", claim.worktree().worktree().path());
        var claimPayload = rpc.payloads.get("agent.claim");
        assertEquals("codex", claimPayload.get("agentName").getAsString());
        assertEquals("T", claimPayload.get("task").getAsString());
        assertEquals("main", claimPayload.get("baseRef").getAsString());
        assertFalse(claimPayload.has("name"), "blank name omitted");
        assertFalse(claimPayload.has("branch"), "null branch omitted");

        rpc.reply = "{\"ok\":true,\"message\":\"done\",\"code\":\"OK\"}";
        assertTrue(c.setAgentWorktreeStatus(r, "/wt/n", "READY", "ship it").ok());
        assertEquals("READY", rpc.payloads.get("agent.status").get("status").getAsString());
        assertEquals("ship it", rpc.payloads.get("agent.status").get("note").getAsString());
        assertEquals("/wt/n", rpc.payloads.get("agent.status").get("worktreePath").getAsString());

        assertTrue(c.commitAgentWorktree(r, "/wt/n", "msg", "Claude", "claude@example.com", true, false).ok());
        var commit = rpc.payloads.get("agent.commit");
        assertEquals("msg", commit.get("message").getAsString());
        assertEquals("Claude", commit.get("authorName").getAsString());
        assertEquals("claude@example.com", commit.get("authorEmail").getAsString());
        assertTrue(commit.get("markReady").getAsBoolean());
        assertFalse(commit.get("forceSensitive").getAsBoolean());

        assertTrue(c.promoteAgentWorktree(r, "/wt/n", "merge", true, false).ok());
        var promote = rpc.payloads.get("agent.promote");
        assertEquals("merge", promote.get("mode").getAsString());
        assertTrue(promote.get("cleanup").getAsBoolean());
        assertFalse(promote.get("force").getAsBoolean());
        c.promoteAgentWorktree(r, "/wt/n", "import", false, true);
        assertEquals("import", rpc.payloads.get("agent.promote").get("mode").getAsString());
        assertTrue(rpc.payloads.get("agent.promote").get("force").getAsBoolean());
        c.promoteAgentWorktree(r, "/wt/n", "switch", false, false);
        assertEquals("switch", rpc.payloads.get("agent.promote").get("mode").getAsString());

        assertTrue(c.restoreCommitFile(r, "abc123", "projects/Demo/view.json", true).ok());
        var restore = rpc.payloads.get("commit.restoreFile");
        assertEquals("abc123", restore.get("sha").getAsString());
        assertEquals("projects/Demo/view.json", restore.get("path").getAsString());
        assertTrue(restore.get("force").getAsBoolean());

        assertEquals(List.of("agent.manifest", "agent.worktrees", "agent.claim", "agent.status", "agent.commit",
            "agent.promote", "agent.promote", "agent.promote", "commit.restoreFile"), rpc.actions);
    }

    @Test
    void agentFailuresBecomeResponsesNotExceptionsForWrites() {
        RpcGitStudioClient down = new RpcGitStudioClient(() -> (a, p) -> {
            throw new GitStudioException("gateway down");
        });
        AgentClaimResponse claim = down.claimAgentWorktree("r", "claude", "t", null, null, null);
        assertFalse(claim.ok());
        assertEquals("ERROR", claim.code());

        FakeRpc rpc = new FakeRpc();
        rpc.reply = "not json";
        RpcGitStudioClient bad = new RpcGitStudioClient(() -> rpc);
        assertFalse(bad.claimAgentWorktree("r", "claude", "t", null, null, null).ok());
        assertFalse(bad.promoteAgentWorktree("r", "/p", "merge", false, false).ok());
        assertFalse(bad.restoreCommitFile("r", "sha", "p", false).ok());

        rpc.reply = "{\"ok\":false,\"message\":\"designers\",\"code\":\"WARNING_DESIGNERS_CONNECTED\"}";
        ActionResponse warn = new RpcGitStudioClient(() -> rpc).promoteAgentWorktree("r", "/p", "merge", false, false);
        assertEquals("WARNING_DESIGNERS_CONNECTED", warn.code());
        // reads throw typed errors when the Gateway rejects them
        rpc.reply = "{\"ok\":false,\"message\":\"nope\",\"code\":\"ERROR\"}";
        assertThrows(GitStudioException.class, () -> new RpcGitStudioClient(() -> rpc).agentWorktrees("r"));
    }

    @Test
    void clientsWithoutAgentSupportDegradeGracefully() {
        MockGitStudioClient mock = new MockGitStudioClient();
        // MockGitStudioClient overrides everything; the interface defaults are exercised through an anonymous minimal client
        io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient minimal =
            (io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient.class},
                (proxy, method, args) -> {
                    if (method.isDefault()) {
                        return java.lang.invoke.MethodHandles.privateLookupIn(
                                io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient.class,
                                java.lang.invoke.MethodHandles.lookup())
                            .unreflectSpecial(method, io.rungsmith.ignition.gitstudio.designer.client.GitStudioClient.class)
                            .bindTo(proxy).invokeWithArguments(args == null ? new Object[0] : args);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        assertTrue(minimal.agentWorktrees("r").isEmpty());
        assertFalse(minimal.claimAgentWorktree("r", "a", "t", null, null, null).ok());
        assertFalse(minimal.promoteAgentWorktree("r", "/p", "merge", false, false).ok());
        assertFalse(minimal.restoreCommitFile("r", "s", "p", false).ok());
        assertEquals(2, mock.agentWorktrees("r").size());
        assertEquals("0.2.0", mock.agentManifest().moduleVersion());
    }

    @Test
    void v03ActionsUseTheGatewayNamesAndPayloadKeys() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);

        rpc.reply = "{\"repoId\":\"r\",\"merging\":true,\"conflicts\":[{\"path\":\"a/view.json\",\"resourceCategory\":\"Perspective View\","
            + "\"conflictBlockCount\":2}]}";
        var conflicts = c.conflicts("r");
        assertTrue(conflicts.merging());
        assertEquals("a/view.json", conflicts.conflicts().get(0).path());
        assertEquals(2, conflicts.conflicts().get(0).conflictBlockCount());

        rpc.reply = "{\"ok\":true,\"message\":\"done\",\"code\":\"OK\"}";
        c.resolveConflict("r", "a/view.json", "manual", "{}");
        c.completeMerge("r", "Merge agent work", true);
        c.abortMerge("r", false);
        c.addRemote("r", "gitlab", "git@gitlab:x/y.git", null, null, "key-1");
        c.addRemote("r", "old", "https://x/y.git", "u", "t");

        rpc.reply = "[{\"id\":\"k1\",\"label\":\"Plant GitLab Ed25519\",\"algorithm\":\"ssh-ed25519\",\"fingerprint\":\"SHA256:abc\","
            + "\"publicKey\":\"ssh-ed25519 AAAA\",\"hasPassphrase\":false,\"createdEpochSeconds\":1}]";
        var keys = c.sshKeys();
        assertEquals(1, keys.size());
        assertEquals("Plant GitLab Ed25519", keys.get(0).label());

        rpc.reply = "{\"id\":\"k2\",\"label\":\"New\",\"algorithm\":\"ssh-ed25519\",\"fingerprint\":\"SHA256:def\",\"publicKey\":\"ssh-ed25519 BBBB\"}";
        assertEquals("k2", c.generateSshKey("New", "pw").id());
        assertEquals("k2", c.importSshKey("Imported", "PRIVATE", null).id());

        rpc.reply = "{\"ok\":true,\"message\":\"done\",\"code\":\"OK\"}";
        c.deleteSshKey("k2");

        rpc.reply = "{\"path\":\"v/view.json\",\"resourceType\":\"Perspective View\",\"supported\":true,\"headline\":\"1 added\","
            + "\"changes\":[{\"kind\":\"ADDED\",\"target\":\"root / CriticalKpi\",\"property\":\"component\",\"summary\":\"Added label\"}]}";
        var semantic = c.semanticDiff("r", "v/view.json", false, "abc123", null);
        assertTrue(semantic.supported());
        assertEquals("ADDED", semantic.changes().get(0).kind());

        rpc.reply = "{\"supported\":true,\"provider\":\"gitlab\",\"remoteName\":\"origin\",\"branch\":\"agent/x\",\"baseBranch\":\"main\","
            + "\"compareUrl\":\"https://gitlab.example/x/-/merge_requests/new\"}";
        var pr = c.prLink("r", "agent/x", "main", "origin");
        assertTrue(pr.supported());
        assertEquals("https://gitlab.example/x/-/merge_requests/new", pr.compareUrl());

        assertEquals(List.of("conflicts.list", "conflicts.resolve", "conflicts.complete", "conflicts.abort", "remote.add",
            "remote.add", "ssh.list", "ssh.generate", "ssh.import", "ssh.delete", "diff.semantic", "pr.link"), rpc.actions);

        // the payload map holds the LAST payload per action: remote.add was last sent without a key
        assertFalse(rpc.payloads.get("remote.add").has("sshKeyId") && !rpc.payloads.get("remote.add").get("sshKeyId").isJsonNull());
        assertEquals("manual", rpc.payloads.get("conflicts.resolve").get("strategy").getAsString());
        assertEquals("{}", rpc.payloads.get("conflicts.resolve").get("content").getAsString());
        assertEquals("a/view.json", rpc.payloads.get("conflicts.resolve").get("path").getAsString());
        assertTrue(rpc.payloads.get("conflicts.complete").get("force").getAsBoolean());
        assertEquals("Merge agent work", rpc.payloads.get("conflicts.complete").get("message").getAsString());
        assertFalse(rpc.payloads.get("conflicts.abort").get("force").getAsBoolean());
        assertEquals("pw", rpc.payloads.get("ssh.generate").get("passphrase").getAsString());
        assertEquals("PRIVATE", rpc.payloads.get("ssh.import").get("privateKey").getAsString());
        assertEquals("k2", rpc.payloads.get("ssh.delete").get("id").getAsString());
        assertEquals("abc123", rpc.payloads.get("diff.semantic").get("commitSha").getAsString());
        assertEquals("v/view.json", rpc.payloads.get("diff.semantic").get("path").getAsString());
        assertEquals("agent/x", rpc.payloads.get("pr.link").get("branch").getAsString());
        assertEquals("main", rpc.payloads.get("pr.link").get("baseBranch").getAsString());
        assertEquals("origin", rpc.payloads.get("pr.link").get("remote").getAsString());
    }

    @Test
    void remoteAddSendsTheSshKeyIdWhenGiven() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        c.addRemote("r", "gitlab", "git@gitlab:x/y.git", null, null, "key-1");
        assertEquals("key-1", rpc.payloads.get("remote.add").get("sshKeyId").getAsString());
        assertEquals("gitlab", rpc.payloads.get("remote.add").get("remote").getAsString());
    }

    @Test
    void v041HardeningActionsUseExactContractsAndRequireRepoId() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        String r = "project:Demo";

        rpc.reply = "{\"valid\":false,\"issues\":[{\"path\":\"a.json\",\"rule\":\"JSON\",\"line\":2,\"column\":3,\"message\":\"bad\"}]}";
        var report = c.validateWorktree(r, "/wt/a");
        assertFalse(report.valid());
        assertEquals(1, report.issues().size());
        assertEquals("/wt/a", rpc.payloads.get("agent.validate").get("worktreePath").getAsString());
        assertEquals(r, rpc.payloads.get("agent.validate").get("repoId").getAsString());

        rpc.reply = "{\"clean\":false,\"mergeBaseSha\":\"abc\",\"liveHeadSha\":\"def\",\"worktreeHeadSha\":\"123\",\"conflictPaths\":[\"a.json\"],\"siblingOverlaps\":[\"b.json\"]}";
        var preview = c.mergePreview(r, "/wt/a");
        assertFalse(preview.clean());
        assertEquals(List.of("a.json"), preview.conflictPaths());
        assertEquals(List.of("b.json"), preview.siblingOverlaps());

        rpc.reply = "{\"ok\":true,\"message\":\"ok\",\"code\":\"OK\"}";
        assertTrue(c.renewAgentLease(r, "/wt/a").ok());
        assertTrue(c.approveAgentWorktree(r, "/wt/a", "1234567890").ok());
        assertEquals("1234567890", rpc.payloads.get("agent.approve").get("expectedSha").getAsString());

        assertTrue(c.promoteAgentWorktree(r, "/wt/a", "merge", "1234567890", true, false).ok());
        assertEquals("1234567890", rpc.payloads.get("agent.promote").get("expectedSha").getAsString());
        assertEquals("merge", rpc.payloads.get("agent.promote").get("mode").getAsString());
        assertTrue(rpc.payloads.get("agent.promote").get("cleanup").getAsBoolean());

        rpc.reply = "[{\"host\":\"github.com\",\"keyType\":\"ssh-ed25519\",\"fingerprint\":\"SHA256:xyz\"}]";
        var hosts = c.listKnownHosts();
        assertEquals(1, hosts.size());
        assertEquals("github.com", hosts.get(0).host());

        rpc.reply = "{\"ok\":true,\"message\":\"ok\",\"code\":\"OK\"}";
        assertTrue(c.addKnownHost("github.com", "ssh-ed25519", "AAAAB3").ok());
        assertEquals("AAAAB3", rpc.payloads.get("ssh.knownHosts.add").get("keyBase64").getAsString());
        assertTrue(c.removeKnownHost("github.com").ok());
        assertEquals("github.com", rpc.payloads.get("ssh.knownHosts.remove").get("host").getAsString());

        assertEquals(List.of("agent.validate", "agent.mergePreview", "agent.renewLease", "agent.approve",
            "agent.promote", "ssh.knownHosts.list", "ssh.knownHosts.add", "ssh.knownHosts.remove"), rpc.actions);

        assertThrows(IllegalArgumentException.class, () -> c.validateWorktree("", "/wt/a"));
        assertThrows(IllegalArgumentException.class, () -> c.approveAgentWorktree(null, "/wt/a", "abc"));
    }

    @Test
    void v05VisualPreviewActionsUseExactContractsAndRequireRepoId() {
        FakeRpc rpc = new FakeRpc();
        RpcGitStudioClient c = new RpcGitStudioClient(() -> rpc);
        String r = "project:Demo";

        rpc.reply = "{\"repoId\":\"project:Demo\",\"worktreePath\":\"/wt/a\",\"currentHeadSha\":\"abc123\","
            + "\"captures\":[{\"id\":\"a1b2c3d4e5f60718\",\"viewPath\":\"Dashboards/AlarmBanner\","
            + "\"resourcePath\":\"com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json\","
            + "\"viewport\":\"desktop\",\"headSha\":\"abc123\",\"baseSha\":\"def456\",\"stale\":false,"
            + "\"renderer\":\"playwright-chromium\",\"hasBeforePng\":true,\"hasAfterPng\":true,\"hasDiffPng\":true}]}";
        var resp = c.listVisualPreviews(r, "/wt/a", "com.inductiveautomation.perspective/views/Dashboards/AlarmBanner/view.json");
        assertEquals(1, resp.captures().size());
        assertEquals("desktop", resp.captures().get(0).viewport());
        assertEquals(r, rpc.payloads.get("agent.listPreviews").get("repoId").getAsString());
        assertEquals("/wt/a", rpc.payloads.get("agent.listPreviews").get("worktreePath").getAsString());

        rpc.reply = "{\"id\":\"a1b2c3d4e5f60718\",\"kind\":\"after\",\"contentType\":\"image/png\",\"base64\":\"AAAA\"}";
        var img = c.getVisualPreviewImage(r, "/wt/a", "a1b2c3d4e5f60718", "after");
        assertEquals("after", img.kind());
        assertEquals("AAAA", img.base64());
        assertEquals("a1b2c3d4e5f60718", rpc.payloads.get("agent.previewImage").get("id").getAsString());

        rpc.reply = "{\"ok\":true,\"message\":\"deleted\",\"code\":\"OK\"}";
        assertTrue(c.deleteVisualPreview(r, "/wt/a", "a1b2c3d4e5f60718", "abc123").ok());
        assertEquals("abc123", rpc.payloads.get("agent.deletePreview").get("expectedHeadSha").getAsString());

        assertEquals(List.of("agent.listPreviews", "agent.previewImage", "agent.deletePreview"), rpc.actions);
        assertThrows(IllegalArgumentException.class, () -> c.listVisualPreviews("", "/wt/a", null));
        assertThrows(IllegalArgumentException.class, () -> c.getVisualPreviewImage(null, "/wt/a", "id", "before"));
        assertThrows(IllegalArgumentException.class, () -> c.deleteVisualPreview("  ", "/wt/a", "id", null));
    }
}
