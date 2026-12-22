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

class StudioV04Test {
    @TempDir Path repo;
    private final List<AuditRecord> audits = new ArrayList<>();
    private final IgnitionSafetyGuard guard =
            new IgnitionSafetyGuard(null, List::of, () -> false, id -> {}, audits::add);
    private final CallerContext caller = new CallerContext("Ada", "host", ApplicationScope.GATEWAY, true);
    private GitStudioService service;
    private Path tree;

    private void init(GitEngine engine) throws Exception {
        engine.initRepo(repo, "main");
        Files.writeString(repo.resolve("project.json"), "{}");
        engine.stage(repo, List.of("project.json"));
        engine.commit(repo, "init", false, null, null);
        service = new GitStudioService(repo, engine, new CredentialStore(null, repo.resolve("local")), guard);
        var claim = (AgentClaimResponse) service.execute("agent.claim", new JsonObject());
        tree = Path.of(claim.worktree().worktree().path());
        assertEquals("system", audits.get(0).getActor());
        audits.clear();
    }

    private JsonObject args(String path) {
        var json = new JsonObject();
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
                service.execute("agent.readFile", file));
        file.addProperty("content", "é\n");
        assertTrue(action("agent.writeFile", file).ok());
        assertEquals(new WorktreeFileContent(tree.toString(), path, "é\n", true, false, 3),
                service.execute("agent.readFile", file));
        assertFalse(Files.exists(repo.resolve(path)));
        Files.write(tree.resolve("binary"), new byte[]{1, 0, 3});
        assertEquals(new WorktreeFileContent(tree.toString(), "binary", "", true, true, 3),
                service.execute("agent.readFile", args("binary")));
        for (String hidden : List.of(".resources/a", "git-worktrees/file", "known_hosts",
                "config/secrets/a", "git-studio-ssh-private", "master.key")) {
            Files.createDirectories(tree.resolve(hidden).getParent());
            Files.writeString(tree.resolve(hidden), "hidden");
        }
        Files.createSymbolicLink(tree.resolve("link"), repo.resolve("project.json"));
        var list = (List<?>) service.execute("agent.listFiles", args(null));
        assertEquals(List.of("binary", path, "project.json"),
                list.stream().map(entry -> ((WorktreeFileEntry) entry).path()).toList());
        assertTrue(((WorktreeFileEntry) list.get(0)).binary());
        JsonObject filtered = args(null);
        filtered.addProperty("prefix", "ignition/");
        assertEquals(List.of(new WorktreeFileEntry(path, 3, "Script Library", false)),
                service.execute("agent.listFiles", filtered));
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
                assertThrows(IllegalArgumentException.class, () -> service.execute(action, file));
        }
        for (String path : List.of("master.key", "config/secrets/test", "known_hosts", "git-studio-credentials.bin",
                ".git/config", ".resources/private", "sub/git-worktrees/file")) {
            JsonObject file = args(path);
            file.addProperty("content", "bad");
            file.addProperty("force", true);
            assertThrows(IllegalArgumentException.class, () -> service.execute("agent.readFile", file));
            for (String action : List.of("agent.writeFile", "agent.deleteFile")) {
                var response = action(action, file);
                assertEquals("WARNING_SENSITIVE", response.code());
                assertEquals(List.of(path), response.blockedPaths());
            }
        }
        JsonObject live = args("project.json");
        live.addProperty("worktreePath", repo.toString());
        assertThrows(IllegalArgumentException.class, () -> service.execute("agent.deleteFile", live));
        assertEquals("{}", Files.readString(repo.resolve("project.json")));
    }

    @Test
    void validatesSyntaxAndUtf8ByteLimitBeforeChangingFiles() throws Exception {
        init(new JGitEmbeddedEngine());
        var file = args("nested/tags.JSON");
        for (String bad : List.of(" ", "{", "{key:1}", "null true", "[1,]")) {
            file.addProperty("content", bad);
            var failure = action("agent.writeFile", file);
            assertEquals("INVALID_JSON", failure.code(), bad);
            assertTrue(failure.message().startsWith("Invalid JSON syntax: "));
        }
        assertFalse(Files.exists(tree.resolve("nested")));
        assertEquals(AuditStatus.BAD.getRawValue(), audits.get(0).getStatusCode());
        file.addProperty("allowInvalidJson", true);
        assertTrue(action("agent.writeFile", file).ok());
        file.addProperty("allowInvalidJson", false);
        file.addProperty("content", "{\"ok\":true}");
        assertTrue(action("agent.writeFile", file).ok());
        var text = args("text");
        String limit = "é".repeat(256 * 1024);
        text.addProperty("content", limit);
        assertTrue(action("agent.writeFile", text).ok());
        assertEquals(limit, ((WorktreeFileContent) service.execute("agent.readFile", text)).content());
        text.addProperty("content", limit + "a");
        assertThrows(IllegalArgumentException.class, () -> action("agent.writeFile", text));
        assertEquals(limit, Files.readString(tree.resolve("text")));
        Files.writeString(tree.resolve("text"), limit + "a");
        assertThrows(IllegalArgumentException.class, () -> service.execute("agent.readFile", text));
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void policyBlocksOnlyConfiguredLiveChangesAndAuditsDenials() throws Exception {
        init(new JGitEmbeddedEngine());
        String actors = "gitstudio.promoteActors", tokens = "gitstudio.blockApiTokenPromote";
        String previousActors = System.getProperty(actors), previousTokens = System.getProperty(tokens);
        try {
            System.setProperty(actors, " bob, DESIGNER ");
            System.setProperty(tokens, "false");
            JsonObject json = args(null);
            json.addProperty("force", true);
            json.addProperty("checkout", true);
            json.addProperty("branch", "feature");
            json.addProperty("content", "secret-data");
            for (String name : List.of("agent.promote", "branch.merge", "branch.checkout", "branch.create",
                    "conflicts.complete", "conflicts.abort", "commit.restoreFile", "discard", "remote.pull")) {
                assertEquals("RBAC_DENIED", action(name, json).code());
                var record = audits.get(audits.size() - 1);
                assertEquals(AuditStatus.BAD_SECURITY_CHECKS_FAILED.getRawValue(), record.getStatusCode());
                assertEquals("RBAC_DENIED", record.getActionValue());
                assertEquals(name, record.getAction());
            }
            json.addProperty("checkout", false);
            assertTrue(action("branch.create", json).ok());
            assertNull(guard.checkLiveMutationPolicy("Bob", true, "branch.merge"));
            System.setProperty(actors, "Ada, DESIGNER");
            System.setProperty(tokens, "true");
            assertEquals("RBAC_DENIED", action("agent.promote", json).code());
            assertNull(guard.checkLiveMutationPolicy("Ada", true, "remote.pull"));
            new GatewayGitStudioRpc(service).dispatch("agent.promote", GitJson.toJson(json));
            var record = audits.get(audits.size() - 1);
            assertEquals("designer", record.getActor());
            assertEquals(ApplicationScope.DESIGNER, record.getOriginatingContext());
            assertEquals("OK", record.getActionValue());
        } finally {
            if (previousActors == null) System.clearProperty(actors); else System.setProperty(actors, previousActors);
            if (previousTokens == null) System.clearProperty(tokens); else System.setProperty(tokens, previousTokens);
        }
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
        json.addProperty("force", true);
        assertTrue(action("remote.push", json).ok());
        json.addProperty("forceWithLease", true);
        assertTrue(action("remote.push", json).ok());
        assertEquals(List.of(false, true), leases);
    }
}
