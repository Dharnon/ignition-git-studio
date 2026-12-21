package io.rungsmith.ignition.gitstudio.common.graph;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphRow;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RefBadge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommitGraphLayoutEngineTest {

    private static CommitInfo commit(String sha, List<String> parents, String subject, List<RefBadge> refs) {
        return new CommitInfo(sha, sha.substring(0, 7), parents, "Nacho", "nacho@example.com", 1734739200L, subject, "", refs);
    }

    @Test
    void linearHistoryUsesSingleLane() {
        List<CommitInfo> commits = List.of(
            commit("ccccccc1", List.of("bbbbbbb1"), "Third", List.of(new RefBadge("main", "LOCAL_BRANCH", null, false))),
            commit("bbbbbbb1", List.of("aaaaaaa1"), "Second", List.of()),
            commit("aaaaaaa1", List.of(), "Initial", List.of())
        );

        var result = CommitGraphLayoutEngine.layout(commits, "ccccccc1", List.of());
        assertEquals(1, result.maxLanes());
        assertEquals(3, result.rows().size());
        assertTrue(result.rows().get(0).head());
        assertEquals(0, result.rows().get(0).lane());
        assertEquals(0, result.rows().get(1).lane());
        assertEquals(0, result.rows().get(2).lane());
        assertTrue(result.rows().get(0).commit().refs().stream().anyMatch(r -> r.type().equals("HEAD")));
    }

    @Test
    void mergeAndParallelBranchesAssignMultipleLanesAndWorktreeBadges() {
        List<CommitInfo> commits = List.of(
            commit("m1111111", List.of("a2222222", "f2222222"), "Merge feature/hmi",
                List.of(new RefBadge("main", "LOCAL_BRANCH", null, false))),
            commit("f2222222", List.of("a1111111"), "Add pump faceplate",
                List.of(new RefBadge("feature/hmi", "LOCAL_BRANCH", null, false))),
            commit("a2222222", List.of("a1111111"), "Fix alarm script", List.of()),
            commit("a1111111", List.of(), "Initial commit", List.of())
        );
        List<WorktreeInfo> worktrees = List.of(
            new WorktreeInfo("main", "/data", "main", "m1111111", "m111111", true, false, false, null, false, 0),
            new WorktreeInfo("wt-hmi", "/data/git-worktrees/wt-hmi", "feature/hmi", "f2222222", "f222222", false, false, true, "review", false, 2)
        );

        var result = CommitGraphLayoutEngine.layout(commits, "m1111111", worktrees);
        assertTrue(result.maxLanes() >= 2, "Expected at least 2 lanes for merge graph");

        GraphRow mergeRow = result.rows().get(0);
        assertTrue(mergeRow.mergeCommit());
        assertTrue(mergeRow.edgesBelow().stream().anyMatch(e -> e.merge()));

        GraphRow featureRow = result.rows().get(1);
        assertTrue(featureRow.commit().refs().stream()
            .anyMatch(r -> "WORKTREE".equals(r.type()) && "wt-hmi".equals(r.name()) && r.locked()));
        assertEquals(0, result.rows().get(3).lane(), "Root commit should converge cleanly");
    }

    @Test
    void emptyCommitListReturnsEmptyLayout() {
        var result = CommitGraphLayoutEngine.layout(List.of(), null, List.of());
        assertTrue(result.rows().isEmpty());
        assertEquals(0, result.maxLanes());
    }
}
