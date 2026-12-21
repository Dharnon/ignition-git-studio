package io.rungsmith.ignition.gitstudio.gateway;

import static org.junit.jupiter.api.Assertions.*;

import io.rungsmith.ignition.gitstudio.gateway.engine.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

class EngineTest {
    @TempDir Path temp;

    static Stream<GitEngine> engines() {
        var engines = new ArrayList<GitEngine>();
        engines.add(new JGitEmbeddedEngine());
        if (NativeGitCliEngine.probe() != null) engines.add(new NativeGitCliEngine());
        return engines.stream();
    }

    private String save(GitEngine e, Path p, String file, String value) throws Exception {
        Files.createDirectories(p.resolve(file).getParent());
        Files.writeString(p.resolve(file), value);
        e.stage(p, List.of(file));
        return e.commit(p, "Save " + file, false, null, null);
    }

    @ParameterizedTest
    @MethodSource("engines")
    void workflow(GitEngine e) throws Exception {
        Path p = temp.resolve("repo"), base = temp.resolve("trees");
        e.initRepo(p, "main");
        assertEquals("main", e.getStatus(p, "r", false, false, 0).branch());
        assertTrue(e.getGraph(p, "r", 20, null, null).rows().isEmpty());
        assertTrue(e.getBranches(p).isEmpty());
        String script = "ignition/script-python/demo/code.py";
        String first = save(e, p, script, "print('hello')\n");
        assertEquals(1, e.getCommitDetail(p, "r", first).additions());
        Files.writeString(p.resolve(script), "print('world')\n");
        var diff = e.getDiff(p, "r", script, false, null, null);
        assertEquals(1, diff.additions());
        assertEquals(1, diff.deletions());
        assertEquals("[{\"start\":7,\"end\":12}]", diff.lines().get(1).inlineSpansJson());
        e.stage(p, List.of(script));
        assertEquals(1, e.getDiff(p, "r", script, true, null, null).additions());
        e.unstage(p, List.of(script));
        e.pushStash(p, "test", true);
        assertEquals(1, e.listStashes(p).size());
        e.popStash(p, 0);
        assertTrue(e.listStashes(p).isEmpty());
        e.discard(p, List.of(script));
        assertEquals("print('hello')\n", Files.readString(p.resolve(script)));
        e.createBranch(p, "topic", null, true);
        String change = save(e, p, "feature.txt", "topic");
        e.checkoutBranch(p, "main");
        save(e, p, "main.txt", "main");
        e.mergeBranch(p, "topic");
        e.createTag(p, "v1", first, "tag");
        var graph = e.getGraph(p, "r", 100, null, null);
        assertEquals(4, graph.rows().size());
        assertTrue(graph.maxLanes() >= 2);
        assertTrue(graph.rows().stream().anyMatch(r -> r.mergeCommit()));
        assertEquals("topic", e.getDiff(p, "r", "feature.txt", false, change, null).newContent());
        assertThrows(
                Exception.class, () -> e.addWorktree(p, base, "duplicate", "main", null, false));
        assertThrows(Exception.class, () -> e.addWorktree(p, base, "../escape", "x", null, true));
        Path wt = Path.of(e.addWorktree(p, base, "review", "review", first, true).path());
        assertEquals(2, e.listWorktrees(p).size());
        assertEquals(0, e.listWorktrees(p).get(1).dirtyCount());
        if (NativeGitCliEngine.probe() != null) {
            var nativeGit = new NativeGitCliEngine();
            assertEquals(0, nativeGit.listWorktrees(p).get(1).dirtyCount());
            assertEquals(wt.toString(), nativeGit.listWorktrees(p).get(1).path());
        }
        assertEquals(
                "SAME",
                e.listWorktreeResources(p, wt).stream()
                        .filter(r -> r.category().equals("Script Library"))
                        .findFirst()
                        .orElseThrow()
                        .liveComparison());
        e.lockWorktree(p, wt, "review");
        assertTrue(e.listWorktrees(p).get(1).locked());
        assertThrows(Exception.class, () -> e.removeWorktree(p, wt, false));
        e.unlockWorktree(p, wt);
        Files.writeString(wt.resolve(script), "other");
        assertTrue(
                e.listWorktreeResources(p, wt).stream()
                        .anyMatch(r -> r.liveComparison().equals("MODIFIED")));
        assertEquals(1, e.diffWorktreeResource(p, "r", wt, script).additions());
        assertThrows(Exception.class, () -> e.removeWorktree(p, wt, false));
        e.removeWorktree(p, wt, true);
        Path pruned = Path.of(e.addWorktree(p, base, "lost", null, null, false).path());
        Files.delete(pruned.resolve(".git"));
        assertEquals(1, e.pruneWorktrees(p));
        e.deleteBranch(p, "topic", false);
    }

    @Test
    void limits() {
        assertTrue(DiffBuilder.build("r", "a", "a", "b", new byte[] {0}, new byte[0]).binary());
        assertTrue(
                DiffBuilder.build("r", "a", "a", "b", new byte[0], "x".repeat(524289).getBytes())
                        .truncated());
    }

    @ParameterizedTest
    @MethodSource("engines")
    void detachedWorktreeAndRestore(GitEngine e) throws Exception {
        Path p = temp.resolve("repo");
        e.initRepo(p, "main");
        save(e, p, ".gitignore", "*.log\n");
        save(e, p, "test.key", "sensitive");
        String first = save(e, p, "dir/a", "old");
        String main = save(e, p, "dir/a", "live");
        Path t = Path.of(e.addWorktree(p, temp.resolve("trees"), "test", null, first, false).path());
        assertNull(new PureJavaWorktreeManager().readAgentMeta(p, t));
        Files.delete(t.resolve("dir/a"));
        Files.writeString(t.resolve("dir/b"), "new");
        Files.writeString(t.resolve("ignored.log"), "ignored");
        assertEquals(List.of("dir/a", "dir/b"), e.listWorktreeDirtyPaths(p, t));
        String sha = e.commitInWorktree(p, t, "detached", "Test", "test@example.com");
        assertEquals(List.of(first), e.getCommitDetail(p, "r", sha).commit().parentShas());
        assertEquals(2, e.getCommitDetail(p, "r", sha).files().size());
        assertTrue(e.listWorktreeDirtyPaths(p, t).isEmpty());
        assertEquals(sha, e.listWorktrees(p).get(1).headSha());
        assertEquals(main, e.getStatus(p, "r", false, false, 0).headSha());
        assertEquals("live", Files.readString(p.resolve("dir/a")));
        assertThrows(Exception.class, () -> e.commitInWorktree(p, p, "bad", null, null));
        for (String path : List.of("../dir/a", ".git/config", "test.key", "dir", "missing"))
            assertThrows(Exception.class, () -> e.restoreFileFromCommit(p, first, path));
        Path external = Files.writeString(temp.resolve("external"), "safe");
        Files.delete(p.resolve("dir/a"));
        Files.createSymbolicLink(p.resolve("dir/a"), external);
        assertThrows(Exception.class, () -> e.restoreFileFromCommit(p, first, "dir/a"));
        assertEquals("safe", Files.readString(external));
        Files.delete(p.resolve("dir/a"));
        e.restoreFileFromCommit(p, first, "dir/a");
        assertEquals("old", Files.readString(p.resolve("dir/a")));
    }

    @ParameterizedTest
    @MethodSource("engines")
    void unbornLinkedBranch(GitEngine e) throws Exception {
        Path p = temp.resolve("repo");
        e.initRepo(p, "main");
        String live = save(e, p, "initial", "data");
        Path t = Path.of(e.addWorktree(p, temp.resolve("trees"), "test", null, live, false).path());
        Path dir = p.resolve(".git/worktrees/test");
        Files.writeString(dir.resolve("HEAD"), "ref: refs/heads/orphan\n");
        assertEquals(List.of("initial"), e.listWorktreeDirtyPaths(p, t));
        String first = e.commitInWorktree(p, t, "first", null, null);
        assertTrue(e.getCommitDetail(p, "r", first).commit().parentShas().isEmpty());
        assertEquals(live, e.getStatus(p, "r", false, false, 0).headSha());
        assertTrue(e.listWorktreeDirtyPaths(p, t).isEmpty());
        assertEquals(0, new PureJavaWorktreeManager().aheadOfBase(p, e.listWorktrees(p).get(1), "missing"));
    }
}
