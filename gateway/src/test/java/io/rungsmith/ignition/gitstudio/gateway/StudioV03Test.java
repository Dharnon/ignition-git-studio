package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import io.rungsmith.ignition.gitstudio.common.GitJson;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.*;
import io.rungsmith.ignition.gitstudio.gateway.engine.*;
import io.rungsmith.ignition.gitstudio.gateway.security.CredentialStore;
import io.rungsmith.ignition.gitstudio.gateway.service.*;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

class StudioV03Test {
    @TempDir Path repo;
    private GitStudioService service;
    private final AtomicBoolean protect = new AtomicBoolean(), connected = new AtomicBoolean();
    private final AtomicInteger scans = new AtomicInteger();

    private void init(GitEngine e) throws Exception {
        e.initRepo(repo, "main");
        var guard = new IgnitionSafetyGuard(null,
                () -> connected.get() ? List.of(new DesignerSessionInfo("id", "user", "demo", "local")) : List.of(),
                protect::get, id -> scans.incrementAndGet());
        service = new GitStudioService(repo, e, new CredentialStore(null, repo.resolve("local")), guard);
    }

    private <T> T call(String action, Map<String, ?> args, Class<T> type) {
        var payload = new HashMap<String, Object>(args);
        payload.putIfAbsent("repoId", "gateway-data");
        return GitJson.fromJson(service.dispatch(action, GitJson.toJson(payload)), type);
    }

    private ActionResponse action(String action, Map<String, ?> args) {
        return call(action, args, ActionResponse.class);
    }

    private String save(GitEngine e, List<String> paths, String value) throws Exception {
        for (String file : paths) Files.writeString(repo.resolve(file), value);
        e.stage(repo, paths);
        return e.commit(repo, "save", false, null, null);
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void merge(GitEngine e) throws Exception {
        init(e);
        var files = List.of("a.txt", "b.txt", "project.json");
        save(e, files, "base\n");
        save(e, List.of("unrelated.txt"), "committed");
        e.createBranch(repo, "feature", "HEAD", true);
        String theirs = save(e, files, "theirs\n");
        e.checkoutBranch(repo, "main");
        String ours = save(e, files, "ours\n");
        Files.writeString(repo.resolve("unrelated.txt"), "unsaved");
        var args = Map.of("branch", "feature");
        var failure = action("branch.merge", args);
        assertEquals("MERGE_CONFLICT", failure.code(), failure.message());
        assertEquals(files, failure.blockedPaths());
        assertEquals("Merge conflicts in 3 file(s)", failure.message());
        assertFalse(failure.rescanned());
        var list = call("conflicts.list", Map.of(), ConflictListResponse.class);
        assertTrue(list.merging());
        assertEquals(3, list.conflicts().size());
        var manifest = list.conflicts().get(2);
        assertEquals("Project Manifest", manifest.resourceCategory());
        assertEquals("ours\n", manifest.oursContent());
        assertEquals("theirs\n", manifest.theirsContent());
        assertEquals("base\n", manifest.baseContent());
        assertTrue(manifest.mergedContent().contains("<<<<<<<"));
        assertEquals(1, manifest.conflictBlockCount());
        assertFalse(action("conflicts.complete", Map.of()).ok());
        assertFalse(action("conflicts.resolve", Map.of("path", "../escape", "strategy", "OURS")).ok());
        assertFalse(action("conflicts.resolve", Map.of("path", "other", "strategy", "MANUAL", "content", "bad")).ok());
        assertFalse(Files.exists(repo.resolve("other")));
        connected.set(true);
        assertEquals("WARNING_DESIGNERS_CONNECTED", action("conflicts.abort", Map.of()).code());
        protect.set(true);
        assertEquals("PROTECTED_MODE", action("conflicts.abort", Map.of("force", true)).code());
        protect.set(false);
        var abort = action("conflicts.abort", Map.of("force", true));
        assertTrue(abort.rescanned(), abort.message());
        assertEquals(1, scans.get());
        assertEquals("unsaved", Files.readString(repo.resolve("unrelated.txt")));
        assertEquals("ours\n", Files.readString(repo.resolve("project.json")));
        assertFalse(e.listConflicts(repo, "").merging());
        connected.set(false);
        assertEquals("MERGE_CONFLICT", action("branch.merge", args).code());
        assertEquals("2", action("conflicts.resolve", Map.of("path", "a.txt", "strategy", "OURS")).detail());
        assertEquals("1", action("conflicts.resolve", Map.of("path", "b.txt", "strategy", "THEIRS")).detail());
        String unresolved = Files.readString(repo.resolve("project.json"));
        for (String invalid : List.of("{", "", "unquoted")) {
            assertEquals("INVALID_JSON", action("conflicts.resolve",
                    Map.of("path", "project.json", "strategy", "MANUAL", "content", invalid)).code());
            assertEquals(unresolved, Files.readString(repo.resolve("project.json")));
            assertEquals(1, e.listConflicts(repo, "").conflicts().size());
        }
        // allowInvalidJson bypass is ignored on conflicts.resolve!
        assertEquals("INVALID_JSON", action("conflicts.resolve", Map.of(
                "path", "project.json", "strategy", "MANUAL", "content", "", "allowInvalidJson", true)).code());
        assertEquals("0", action("conflicts.resolve", Map.of(
                "path", "project.json", "strategy", "MANUAL", "content", "{\"title\":\"Resolved\"}")).detail());
        assertTrue(e.listConflicts(repo, "").merging());
        connected.set(true);
        assertEquals("WARNING_DESIGNERS_CONNECTED", action("conflicts.complete", Map.of()).code());
        protect.set(true);
        assertEquals("PROTECTED_MODE", action("conflicts.complete", Map.of("force", true)).code());
        protect.set(false);
        var complete = action("conflicts.complete", Map.of("force", true));
        assertTrue(complete.rescanned(), complete.message());
        assertEquals(2, scans.get());
        assertEquals(List.of(ours, theirs), e.getCommitDetail(repo, "", complete.detail()).commit().parentShas());
        assertEquals("ours\n", Files.readString(repo.resolve("a.txt")));
        assertEquals("theirs\n", Files.readString(repo.resolve("b.txt")));
        assertEquals("{\"title\":\"Resolved\"}", Files.readString(repo.resolve("project.json")));
        assertFalse(e.listConflicts(repo, "").merging());
        assertFalse(action("conflicts.abort", Map.of("force", true)).ok());
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void conflictedPromotionKeepsWorktree(GitEngine e) throws Exception {
        init(e);
        save(e, List.of("project.json"), "{\"title\":\"Base\"}");
        var claim = call("agent.claim", Map.of("agentName", "qa", "task", "test"), AgentClaimResponse.class);
        var tree = claim.worktree().worktree().path();
        Files.writeString(Path.of(tree, "project.json"), "{\"title\":\"Agent\"}");
        assertTrue(action("agent.commit", Map.of("worktreePath", tree, "message", "agent", "markReady", true)).ok());
        save(e, List.of("project.json"), "{\"title\":\"Local\"}");
        var approval = action("agent.approve", Map.of("worktreePath", tree));
        assertEquals("MERGE_CONFLICT", approval.code(), approval.message());
        assertEquals(List.of("project.json"), approval.blockedPaths());
        assertEquals(0, scans.get());
        assertTrue(Files.isDirectory(Path.of(tree)));
        assertEquals("{\"title\":\"Local\"}", Files.readString(repo.resolve("project.json")));
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void deletedStage(GitEngine e) throws Exception {
        init(e);
        save(e, List.of("a.txt"), "base");
        e.createBranch(repo, "delete", "HEAD", true);
        Files.delete(repo.resolve("a.txt"));
        try (var git = org.eclipse.jgit.api.Git.open(repo.toFile())) {
            git.rm().setCached(true).addFilepattern("a.txt").call();
        }
        e.commit(repo, "remove", false, null, null);
        e.checkoutBranch(repo, "main");
        save(e, List.of("a.txt"), "ours");
        assertThrows(MergeConflictException.class, () -> e.mergeBranch(repo, "delete"));
        assertNull(e.listConflicts(repo, "").conflicts().get(0).theirsContent());
        assertEquals(0, e.resolveConflict(repo, "a.txt", "THEIRS", null));
        assertFalse(Files.exists(repo.resolve("a.txt")));
        e.completeMerge(repo, "delete a", null, null);
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void semanticAndLinks(GitEngine e) throws Exception {
        init(e);
        save(e, List.of("project.json"), "{\"title\":\"old\"}");
        Files.writeString(repo.resolve("project.json"), "{\"title\":\"new\"}");
        var diff = call("diff.semantic", Map.of("path", "project.json"), SemanticDiffResponse.class);
        assertEquals("Project Manifest", diff.resourceType());
        assertEquals("title", diff.changes().get(0).property());
        assertEquals("MODIFIED", diff.changes().get(0).kind());
        for (String provider : List.of("github", "gitlab")) {
            String host = provider + ".com";
            for (String prefix : List.of("https://" + host + "/", "git@" + host + ":", "ssh://git@" + host + "/")) {
                var added = action("remote.add", Map.of("url", prefix + "owner/demo.git"));
                assertTrue(added.ok(), added.message());
                var link = call("pr.link", Map.of("branch", "feature/test", "baseBranch", "dev"), PrLinkInfo.class);
                assertEquals(provider, link.provider(), prefix);
                assertEquals("https://" + host + "/owner/demo" + (provider.equals("github")
                        ? "/compare/dev...feature%2Ftest?expand=1"
                        : "/-/merge_requests/new?merge_request[source_branch]=feature%2Ftest&merge_request[target_branch]=dev"),
                        link.compareUrl());
                assertTrue(action("remote.remove", Map.of()).ok());
            }
        }
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void otherProviders(GitEngine e) throws Exception {
        init(e);
        save(e, List.of("project.json"), "{\"title\":\"Demo\"}");
        for (var pair : Map.of(
                "git@ssh.dev.azure.com:v3/org/project/demo",
                "https://dev.azure.com/org/project/_git/demo/pullrequestcreate?sourceRef=main&targetRef=release",
                "https://bitbucket.org/team/demo.git",
                "https://bitbucket.org/team/demo/pull-requests/new?source=main&dest=release",
                "ssh://git@gitea.example.org:2222/team/demo.git",
                "https://gitea.example.org/team/demo/compare/release...main").entrySet()) {
            e.addRemote(repo, "upstream", pair.getKey());
            var link = call("pr.link", Map.of("remote", "upstream", "baseBranch", "release"), PrLinkInfo.class);
            assertEquals(pair.getValue(), link.compareUrl());
            e.removeRemote(repo, "upstream");
        }
    }

    @ParameterizedTest
    @MethodSource("io.rungsmith.ignition.gitstudio.gateway.EngineTest#engines")
    void worktreeSemanticDiffPrefersViewJson(GitEngine e) throws Exception {
        init(e);
        String relDir = "com.inductiveautomation.perspective/views/Alarms/AlarmBanner";
        Path viewDir = repo.resolve(relDir);
        Files.createDirectories(viewDir);
        Files.writeString(viewDir.resolve("resource.json"), "{\"scope\":\"G\",\"version\":1,\"files\":[\"view.json\"]}");
        Files.writeString(viewDir.resolve("view.json"),
                "{\"props\":{\"defaultSize\":{\"width\":1280,\"height\":44}},\"root\":{\"type\":\"ia.container.flex\",\"children\":[]}}");
        e.stage(repo, List.of(relDir + "/resource.json", relDir + "/view.json"));
        e.commit(repo, "baseline view", false, null, null);

        var claim = call("agent.claim", Map.of("agentName", "claude", "task", "kpi banner"), AgentClaimResponse.class);
        Path tree = Path.of(claim.worktree().worktree().path());
        Path wtViewDir = tree.resolve(relDir);
        Files.writeString(wtViewDir.resolve("resource.json"), "{\"scope\":\"G\",\"version\":2,\"files\":[\"view.json\"]}");
        Files.writeString(wtViewDir.resolve("view.json"),
                "{\"props\":{\"defaultSize\":{\"width\":1280,\"height\":56}},\"root\":{\"type\":\"ia.container.flex\",\"children\":[{\"type\":\"ia.display.kpi\",\"meta\":{\"name\":\"CriticalKpi\"}}]}}");
        assertTrue(action("agent.commit", Map.of("worktreePath", tree.toString(), "message", "update banner")).ok());

        var diff = call("diff.semantic", Map.of("path", relDir, "worktreePath", tree.toString()), SemanticDiffResponse.class);
        assertTrue(diff.supported(), diff.headline());
        assertEquals("Perspective View", diff.resourceType());
        assertTrue(diff.path().endsWith("/view.json"), diff.path());
        assertFalse(diff.changes().isEmpty());

        Path uninit = Files.createDirectories(repo.resolve("uninit-sub"));
        var uninitGuard = new IgnitionSafetyGuard(null, List::of, () -> false, id -> {});
        var uninitService = new GitStudioService(uninit, e, new CredentialStore(null, repo.resolve("uninit-local")), uninitGuard);
        var uninitConflicts = GitJson.fromJson(
                uninitService.dispatch("conflicts.list", "{\"repoId\":\"gateway-data\"}"), ConflictListResponse.class);
        assertFalse(uninitConflicts.merging());
        assertTrue(uninitConflicts.conflicts().isEmpty());
    }
}
