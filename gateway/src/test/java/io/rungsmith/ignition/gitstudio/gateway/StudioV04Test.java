package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import com.inductiveautomation.ignition.common.audit.AuditRecord;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class StudioV04Test {
    @TempDir Path repo;
    private final List<AuditRecord> audits = new ArrayList<>();
    private final IgnitionSafetyGuard guard =
            new IgnitionSafetyGuard(null, List::of, () -> false, id -> {}, audits::add);
    private final CallerContext caller =
            new CallerContext("Ada", "host", ApplicationScope.GATEWAY, true, Set.of(), null, true);
    private final CallerContext human =
            new CallerContext("Reviewer", "host", ApplicationScope.GATEWAY, false, Set.of(), null, true);
    private GitStudioService service;
    private Path tree;

    private void init(GitEngine engine) throws Exception {
        System.setProperty("gitstudio.allowAgentGatewayData", "true");
        engine.initRepo(repo, "main");
        Files.writeString(repo.resolve("project.json"), "{\"title\":\"Demo\"}");
        engine.stage(repo, List.of("project.json"));
        engine.commit(repo, "init", false, null, null);
        service = new GitStudioService(repo, engine, new CredentialStore(null, repo.resolve("local")), guard);
        var claimArgs = new JsonObject();
        claimArgs.addProperty("repoId", "gateway-data");
        claimArgs.addProperty("agentName", "ada");
        claimArgs.addProperty("task", "test");
        var claim = (AgentClaimResponse) service.execute("agent.claim", claimArgs, caller);
        assertTrue(claim.ok(), claim.message());
        tree = Path.of(claim.worktree().worktree().path());
        assertEquals("Ada", audits.get(0).getActor());
        audits.clear();
    }

    @AfterEach
    void clearProps() {
        for (String key : List.of(
                "gitstudio.allowAgentGatewayData",
                "gitstudio.promoteActors",
                "gitstudio.blockApiTokenPromote",
                "gitstudio.allowApiTokenPrivileged",
                "gitstudio.adminActors",
                "gitstudio.releaserActors",
                "gitstudio.reviewerActors")) {
            System.clearProperty(key);
        }
    }

    private JsonObject args(String path) {
        var json = new JsonObject();
        json.addProperty("repoId", "gateway-data");
        json.addProperty("worktreePath", tree.toString());
        if (path != null) json.addProperty("path", path);
        return json;
    }

    private ActionResponse action(String action, JsonObject args) throws Exception {
        return (ActionResponse) service.execute(action, args, caller);
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void remoteEditing(GitEngine engine) throws Exception {
        init(engine);
        String path = "ignition/script-python/demo/code.py";
        JsonObject file = args(path);
        assertEquals(new WorktreeFileContent(tree.toString(), path, "", false, false, 0),
                service.execute("agent.readFile", file, caller));
        file.addProperty("content", "é\n");
        assertTrue(action("agent.writeFile", file).ok());
        assertEquals(new WorktreeFileContent(tree.toString(), path, "é\n", true, false, 3),
                service.execute("agent.readFile", file, caller));
        assertFalse(Files.exists(repo.resolve(path)));
        Files.write(tree.resolve("icon.png"), new byte[]{1, 0, 3});
        assertEquals(new WorktreeFileContent(tree.toString(), "icon.png", "", true, true, 3),
                service.execute("agent.readFile", args("icon.png"), caller));
        for (String hidden : List.of(".resources/a", "git-worktrees/file", "known_hosts",
                "config/secrets/a", "git-studio-ssh-private", "master.key")) {
            Files.createDirectories(tree.resolve(hidden).getParent());
            Files.writeString(tree.resolve(hidden), "hidden");
        }
        Files.createSymbolicLink(tree.resolve("link"), repo.resolve("project.json"));
        var page = (WorktreeFilePage) service.execute("agent.listFiles", args(null), caller);
        assertEquals(List.of("icon.png", path, "project.json"),
                page.files().stream().map(WorktreeFileEntry::path).toList());
        assertTrue(page.files().get(0).binary());
        assertFalse(page.truncated());
        JsonObject filtered = args(null);
        filtered.addProperty("prefix", "ignition/");
        var filteredPage = (WorktreeFilePage) service.execute("agent.listFiles", filtered, caller);
        assertEquals(List.of(new WorktreeFileEntry(path, 3, "Script Library", false)),
                filteredPage.files());
        file.addProperty("content", "");
        assertTrue(action("agent.writeFile", file).ok());
        assertEquals("", Files.readString(tree.resolve(path)));
        assertTrue(action("agent.deleteFile", file).ok());
        assertTrue(action("agent.deleteFile", file).ok());
        assertFalse(Files.exists(tree.resolve(path)));
        assertEquals(4, audits.size());
        assertEquals("agent.deleteFile", audits.get(3).getAction());
        var first = audits.get(0);
        assertEquals("Ada", first.getActor());
        assertEquals("host", first.getActorHost());
        assertEquals(ApplicationScope.GATEWAY, first.getOriginatingContext());
        assertEquals("gateway-data", first.getActionTarget());
        assertEquals("OK", first.getActionValue());
        assertEquals(AuditStatus.GOOD.getRawValue(), first.getStatusCode());
    }

    @Test
    void rejectsTraversalAndReservedFiles() throws Exception {
        init(new JGitEmbeddedEngine());
        Files.createSymbolicLink(tree.resolve("escape"), repo);
        for (String path : List.of("../outside", "/absolute", "folder/../../x", "escape/project.json", "a\\b", "master.key/", "a.json/")) {
            JsonObject file = args(path);
            file.addProperty("content", "bad");
            for (String action : List.of("agent.writeFile", "agent.deleteFile", "agent.readFile"))
                assertThrows(IllegalArgumentException.class, () -> service.execute(action, file, caller));
        }
        for (String path : List.of("master.key", "config/secrets/test", "known_hosts", "git-studio-credentials.bin",
                ".git/config", ".resources/private", "sub/git-worktrees/file")) {
            JsonObject file = args(path);
            file.addProperty("content", "bad");
            file.addProperty("force", true);
            assertThrows(IllegalArgumentException.class, () -> service.execute("agent.readFile", file, caller));
            for (String action : List.of("agent.writeFile", "agent.deleteFile")) {
                var response = action(action, file);
                assertEquals("WARNING_SENSITIVE", response.code());
                assertEquals(List.of(path), response.blockedPaths());
            }
        }
        JsonObject live = args("project.json");
        live.addProperty("worktreePath", repo.toString());
        assertThrows(IllegalArgumentException.class, () -> service.execute("agent.deleteFile", live, caller));
        assertEquals("{\"title\":\"Demo\"}", Files.readString(repo.resolve("project.json")));
    }

    @Test
    void validatesSyntaxAndUtf8ByteLimitBeforeChangingFiles() throws Exception {
        init(new JGitEmbeddedEngine());
        var file = args("tags.json");
        for (String bad : List.of(" ", "{", "{key:1}", "null true", "[1,]")) {
            file.addProperty("content", bad);
            var failure = action("agent.writeFile", file);
            assertEquals("INVALID_JSON", failure.code(), bad);
            assertTrue(failure.message().startsWith("Invalid JSON syntax: "));
        }
        assertFalse(Files.exists(tree.resolve("tags.json")));
        assertEquals(AuditStatus.BAD.getRawValue(), audits.get(0).getStatusCode());
        file.addProperty("allowDraftInvalidJson", true);
        assertTrue(action("agent.writeFile", file).ok());
        file.addProperty("allowDraftInvalidJson", false);
        file.addProperty("content", "{\"tags\":[]}");
        assertTrue(action("agent.writeFile", file).ok());

        var text = args("ignition/script-python/demo/code.py");
        String limit = "é".repeat(256 * 1024);
        text.addProperty("content", limit);
        assertTrue(action("agent.writeFile", text).ok());
        assertEquals(limit, ((WorktreeFileContent) service.execute("agent.readFile", text, caller)).content());
        text.addProperty("content", limit + "a");
        assertThrows(IllegalArgumentException.class, () -> action("agent.writeFile", text));
        assertEquals(limit, Files.readString(tree.resolve("ignition/script-python/demo/code.py")));
        Files.writeString(tree.resolve("ignition/script-python/demo/code.py"), limit + "a");
        assertThrows(IllegalArgumentException.class, () -> service.execute("agent.readFile", text, caller));
    }

    @Test
    void policyBlocksAgentOnAllLiveAndAdminOpsAndAuditsDenials() throws Exception {
        init(new JGitEmbeddedEngine());
        System.setProperty("gitstudio.promoteActors", " bob, DESIGNER ");
        JsonObject json = args(null);
        json.addProperty("force", true);
        json.addProperty("checkout", true);
        json.addProperty("branch", "feature");
        json.addProperty("content", "data");
        for (String name : List.of("agent.promote", "agent.approve", "branch.merge", "branch.checkout",
                "branch.create", "conflicts.complete", "conflicts.abort", "commit.restoreFile",
                "discard", "remote.pull", "worktree.importResource", "ssh.generate", "rescan")) {
            assertEquals("RBAC_DENIED", action(name, json).code(), name);
            var record = audits.get(audits.size() - 1);
            assertEquals(AuditStatus.BAD_SECURITY_CHECKS_FAILED.getRawValue(), record.getStatusCode());
            assertEquals("RBAC_DENIED", record.getActionValue());
            assertEquals(name, record.getAction());
        }
        // API tokens stay AGENT even when promoteActors is set unless allowApiTokenPrivileged=true.
        assertNotNull(guard.checkLiveMutationPolicy("Bob", true, "branch.merge"));
        assertNull(guard.checkLiveMutationPolicy("Bob", false, "branch.merge"));

        // Verified human Designer session in promoteActors can perform branch.create.
        var rpc = new GatewayGitStudioRpc(
                service, () -> TestSessions.designer("DESIGNER", "demo", "127.0.0.1", true), () -> "demo");
        json.addProperty("checkout", false);
        var rpcRes = GitJson.fromJson(rpc.dispatch("branch.create", GitJson.toJson(json)), ActionResponse.class);
        assertTrue(rpcRes.ok(), rpcRes.message());
        var record = audits.get(audits.size() - 1);
        assertEquals("DESIGNER", record.getActor());
        assertEquals(ApplicationScope.DESIGNER, record.getOriginatingContext());
        assertEquals("OK", record.getActionValue());
    }

    @Test
    void onlyExplicitLeaseFlagChangesPushMode() throws Exception {
        List<Boolean> leases = new ArrayList<>();
        var engine = (GitEngine) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{GitEngine.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isRepository" -> true;
                    case "listRemotes" -> List.of(new RemoteInfo("origin", "https://example.org/repo",
                            "https://example.org/repo", false, null));
                    case "push" -> {
                        leases.add((Boolean) args[4]);
                        yield "pushed";
                    }
                    default -> throw new AssertionError(method.getName());
                });
        service = new GitStudioService(repo, engine, new CredentialStore(null, repo.resolve("local")), guard);
        var json = new JsonObject();
        json.addProperty("repoId", "gateway-data");
        json.addProperty("force", true);
        assertTrue(((ActionResponse) service.execute("remote.push", json, human)).ok());
        json.addProperty("forceWithLease", true);
        assertTrue(((ActionResponse) service.execute("remote.push", json, human)).ok());
        assertEquals(List.of(false, true), leases);
    }
}
