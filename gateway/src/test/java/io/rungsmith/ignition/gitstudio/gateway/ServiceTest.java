package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import io.rungsmith.ignition.gitstudio.common.*;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.rpc.*;
import io.rungsmith.ignition.gitstudio.gateway.security.*;
import io.rungsmith.ignition.gitstudio.gateway.service.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ServiceTest {
    @TempDir Path data;
    GatewayGitStudioRpc rpc;

    @AfterEach
    void clearProps() {
        System.clearProperty("gitstudio.allowLegacyPromoteModes");
    }

    ActionResponse call(String action, Map<String, ?> fields) {
        var args = new HashMap<String, Object>(fields);
        args.put("repoId", "project:demo");
        return GitJson.fromJson(rpc.dispatch(action, GitJson.toJson(args)), ActionResponse.class);
    }

    private GatewayGitStudioRpc designerRpc(GitStudioService service) {
        return new GatewayGitStudioRpc(
                service, () -> TestSessions.designer("engineer", "demo", "127.0.0.1", true), () -> "demo");
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void guards(GitEngine e) throws Exception {
        System.setProperty("gitstudio.allowLegacyPromoteModes", "true");
        Path project = Files.createDirectories(data.resolve("projects/demo"));
        Files.createDirectories(data.resolve("projects/.resources"));
        Files.writeString(project.resolve("project.json"), "{\"title\":\"Demo\"}");
        var protect = new AtomicBoolean();
        var scans = new AtomicInteger();
        var guard =
                new IgnitionSafetyGuard(
                        null,
                        () -> List.of(new DesignerSessionInfo("id", "user", "demo", "localhost")),
                        protect::get,
                        id -> scans.incrementAndGet());
        var service =
                new GitStudioService(
                        data, e, new CredentialStore(null, data.resolve("local")), guard);
        rpc = designerRpc(service);
        assertEquals(2, service.overview().repos().size());
        assertTrue(call("repo.init", Map.of("initialCommit", true)).ok());
        String payload = GitJson.toJson(Map.of("repoId", "project:demo"));
        assertEquals(service.dispatch("status", payload), rpc.dispatch("status", payload));
        Files.writeString(project.resolve("test.key"), "key");
        assertEquals(List.of("test.key"), call("stage", Map.of("all", true)).blockedPaths());
        assertTrue(call("stage", Map.of("all", true, "forceSensitive", true)).ok());
        assertTrue(call("unstage", Map.of("all", true)).ok());
        assertFalse(call("stage", Map.of("paths", List.of("../escape"))).ok());
        String wt = call("worktree.add", Map.of("name", "preview", "createBranch", true)).detail();
        Files.writeString(Path.of(wt).resolve("project.json"), "{\"title\":\"New\"}");
        assertEquals("human", agents().get(0).meta().agentName());
        assertEquals("WORKING", agents().get(0).meta().status());
        var restore = new HashMap<String, Object>(Map.of("sha", "HEAD", "path", "project.json"));
        var promote = new HashMap<String, Object>(Map.of("worktreePath", wt, "mode", "import"));
        assertEquals("WARNING_DESIGNERS_CONNECTED", call("commit.restoreFile", restore).code());
        assertEquals("WARNING_DESIGNERS_CONNECTED", call("agent.promote", promote).code());
        restore.put("force", true);
        promote.put("forceActiveDesigners", true);
        protect.set(true);
        assertEquals("PROTECTED_MODE", call("commit.restoreFile", restore).code());
        assertEquals("PROTECTED_MODE", call("agent.promote", promote).code());
        protect.set(false);
        restore.put("path", "test.key");
        assertFalse(call("commit.restoreFile", restore).ok());
        assertEquals(0, scans.get());
        var args =
                new HashMap<String, Object>(
                        Map.of("worktreePath", wt, "resourceRelativePath", "project.json"));
        assertEquals("WARNING_DESIGNERS_CONNECTED", call("worktree.importResource", args).code());
        args.put("forceActiveDesigners", true);
        protect.set(true);
        assertEquals("PROTECTED_MODE", call("worktree.importResource", args).code());
        protect.set(false);
        assertTrue(call("worktree.importResource", args).rescanned());
        assertEquals("{\"title\":\"New\"}", Files.readString(project.resolve("project.json")));
        args.put("resourceRelativePath", "../outside");
        assertFalse(call("worktree.importResource", args).ok());
        assertEquals(1, scans.get());
    }

    private AgentWorktreeInfo claim(String name) {
        String result = rpc.dispatch("agent.claim", GitJson.toJson(Map.of(
                "repoId", "project:demo", "agentName", name, "task", "Update demo!")));
        var response = GitJson.fromJson(result, AgentClaimResponse.class);
        assertTrue(response.ok(), result);
        return response.worktree();
    }

    private List<AgentWorktreeInfo> agents() {
        return List.of(GitJson.fromJson(rpc.dispatch("agent.worktrees",
                GitJson.toJson(Map.of("repoId", "project:demo"))), AgentWorktreeInfo[].class));
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void parallelAgents(GitEngine e) throws Exception {
        System.setProperty("gitstudio.allowLegacyPromoteModes", "true");
        Path project = Files.createDirectories(data.resolve("projects/demo"));
        String view = "com.inductiveautomation.perspective/views/Home/view.json";
        String code = "ignition/script-python/demo/code.py";
        Files.createDirectories(project.resolve(view).getParent());
        Files.writeString(project.resolve(view), "{\"root\":{\"type\":\"ia.container.flex\",\"children\":[]}}");
        Files.createDirectories(project.resolve(code).getParent());
        Files.writeString(project.resolve(code), "old");
        var scans = new AtomicInteger();
        var guard = new IgnitionSafetyGuard(null, List::of, () -> false, id -> scans.incrementAndGet());
        rpc = designerRpc(new GitStudioService(
                data, e, new CredentialStore(null, data.resolve("local")), guard));
        String first = call("repo.init", Map.of("initialCommit", true)).detail();
        var manifest = GitJson.fromJson(rpc.dispatch("agent.manifest", "{}"), AgentManifestResponse.class);
        assertEquals(List.of("project:demo"), manifest.repoIds());
        assertEquals("0.4.1", manifest.moduleVersion());
        assertEquals(GitStudioService.AGENT_ROUTES.size(), manifest.endpoints().size());
        assertTrue(manifest.endpoints().containsAll(GitStudioService.AGENT_ROUTES.values()));
        var claude = CompletableFuture.supplyAsync(() -> claim("Claude"));
        var codex = CompletableFuture.supplyAsync(() -> claim("codex"));
        String a = claude.get().worktree().path(), b = codex.get().worktree().path();
        assertNotEquals(a, b);
        assertEquals("agent/claude/update-demo", claude.get().worktree().branch());
        assertEquals("main", codex.get().meta().baseBranch());
        Files.writeString(Path.of(a, view), "{\"root\":{\"type\":\"ia.container.coord\",\"children\":[]}}");
        Files.writeString(Path.of(b, code), "code");
        Files.writeString(Path.of(b, "test.key"), "test");
        var warning = call("agent.commit", Map.of("worktreePath", b, "message", "danger"));
        assertEquals("WARNING_SENSITIVE", warning.code());
        assertEquals(List.of("test.key"), warning.blockedPaths());
        Files.delete(Path.of(b, "test.key"));
        for (var t : List.of(a, b)) {
            var result = call("agent.commit", Map.of("worktreePath", t, "message", "save", "markReady", true));
            assertTrue(result.ok(), result.message());
            assertEquals(List.of(first), e.getCommitDetail(project, "r", result.detail()).commit().parentShas());
            assertEquals("old", Files.readString(project.resolve(code)));
            var live = e.getStatus(project, "r", false, false, 0);
            assertEquals(first, live.headSha());
            assertTrue(live.files().isEmpty());
            assertTrue(Files.exists(project.resolve(".git/worktrees/" + Path.of(t).getFileName()
                    + "/git-studio-agent.json")));
        }
        assertEquals(2, agents().size());
        for (var agent : agents()) {
            assertEquals("READY", agent.meta().status());
            assertEquals(1, agent.aheadOfBase());
            assertEquals(1, agent.changedResources().size());
            assertFalse(agent.hasConflictsWithLive());
            assertNotNull(agent.mergePreview());
            assertTrue(agent.mergePreview().clean());
            assertEquals(0, agent.worktree().dirtyCount());
        }
        Files.writeString(project.resolve(view), "dirty");
        assertTrue(agents().stream().anyMatch(AgentWorktreeInfo::hasConflictsWithLive));
        Files.writeString(project.resolve(view), "{\"root\":{\"type\":\"ia.container.flex\",\"children\":[]}}");
        for (String t : List.of(a, b)) {
            var approve = call("agent.approve", Map.of("worktreePath", t));
            assertTrue(approve.ok(), approve.message());
            var result = call("agent.promote", Map.of("worktreePath", t, "cleanup", true));
            assertTrue(result.rescanned(), result.message());
            assertFalse(Files.exists(Path.of(t)));
        }
        assertEquals("main", e.getStatus(project, "r", false, false, 0).branch());
        assertTrue(Files.readString(project.resolve(view)).contains("ia.container.coord"));
        assertEquals("code", Files.readString(project.resolve(code)));
        assertTrue(agents().isEmpty());
        var next = claim("Claude");
        assertTrue(next.worktree().name().endsWith("-2"));
        String t = next.worktree().path();
        assertFalse(call("agent.status", Map.of("worktreePath", t, "status", "BAD")).ok());
        assertTrue(call("agent.status", Map.of("worktreePath", t, "status", "READY", "note", "ok")).ok());
        Files.writeString(Path.of(t, code), "import");
        assertTrue(call("agent.commit", Map.of("worktreePath", t, "message", "import")).ok());
        assertTrue(call("agent.approve", Map.of("worktreePath", t)).ok());
        assertTrue(call("agent.promote", Map.of("worktreePath", t, "mode", "import")).rescanned());
        assertEquals("import", Files.readString(project.resolve(code)));
        assertEquals("MERGED", agents().get(0).meta().status());
        assertEquals("ok", agents().get(0).meta().note());
        assertTrue(call("commit.restoreFile", Map.of("sha", first, "path", view)).rescanned());
        assertTrue(Files.readString(project.resolve(view)).contains("ia.container.flex"));
        assertEquals("import", Files.readString(project.resolve(code)));
        assertEquals(4, scans.get());
        e.stage(project, List.of(view, code));
        e.commit(project, "save restored file", false, null, null);
        assertTrue(call("agent.status", Map.of("worktreePath", t, "status", "READY")).ok());
        assertTrue(call("agent.approve", Map.of("worktreePath", t)).ok());
        var switched = call("agent.promote", Map.of("worktreePath", t, "mode", "switch"));
        assertTrue(switched.rescanned(), switched.message());
        assertTrue(e.getStatus(project, "r", false, false, 0).detachedHead());
        assertTrue(Files.readString(project.resolve(view)).contains("ia.container.coord"));
        assertEquals(5, scans.get());
    }
}
