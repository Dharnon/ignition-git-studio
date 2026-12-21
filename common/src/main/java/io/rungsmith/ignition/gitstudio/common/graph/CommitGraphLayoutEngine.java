package io.rungsmith.ignition.gitstudio.common.graph;

import io.rungsmith.ignition.gitstudio.common.model.GitModels.CommitInfo;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphEdge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.GraphRow;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.RefBadge;
import io.rungsmith.ignition.gitstudio.common.model.GitModels.WorktreeInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic multi-lane topological Git commit graph layout engine.
 * Produces identical lane coordinates and edge lists for both the React SVG WebUI
 * and the Designer Swing Graphics2D JTable cell renderer.
 */
public final class CommitGraphLayoutEngine {
    public static final int PALETTE_SIZE = 8;

    private record LaneSlot(String commitSha, int colorIndex) {}

    private CommitGraphLayoutEngine() {
    }

    public static LayoutResult layout(
        List<CommitInfo> commits,
        String headSha,
        List<WorktreeInfo> worktrees
    ) {
        if (commits == null || commits.isEmpty()) {
            return new LayoutResult(List.of(), 0);
        }

        Map<String, List<WorktreeInfo>> wtByBranch = new HashMap<>();
        Map<String, List<WorktreeInfo>> wtBySha = new HashMap<>();
        if (worktrees != null) {
            for (WorktreeInfo wt : worktrees) {
                if (wt.main()) {
                    continue;
                }
                if (!wt.detached() && wt.branch() != null && !wt.branch().isBlank()) {
                    wtByBranch.computeIfAbsent(wt.branch(), k -> new ArrayList<>()).add(wt);
                } else if (wt.headSha() != null && !wt.headSha().isBlank()) {
                    wtBySha.computeIfAbsent(wt.headSha(), k -> new ArrayList<>()).add(wt);
                }
            }
        }

        List<LaneSlot> active = new ArrayList<>();
        List<GraphRow> rows = new ArrayList<>(commits.size());
        int nextColor = 0;
        int maxLanes = 1;

        for (CommitInfo raw : commits) {
            String sha = raw.sha();
            List<String> parents = raw.parentShas() == null ? List.of() : raw.parentShas();

            // Snapshot incoming lanes from the row above
            List<GraphEdge> edgesAbove = new ArrayList<>();
            List<Integer> matchingIndices = new ArrayList<>();
            for (int i = 0; i < active.size(); i++) {
                LaneSlot slot = active.get(i);
                if (slot != null && sha.equals(slot.commitSha())) {
                    matchingIndices.add(i);
                }
            }

            int lane;
            int colorIndex;
            if (matchingIndices.isEmpty()) {
                lane = firstEmptyOrAppend(active);
                colorIndex = nextColor++ % PALETTE_SIZE;
                setOrAppend(active, lane, new LaneSlot(sha, colorIndex));
            } else {
                lane = matchingIndices.get(0);
                colorIndex = active.get(lane).colorIndex();
            }

            // Edges entering this row from the row above
            for (int i = 0; i < active.size(); i++) {
                LaneSlot slot = active.get(i);
                if (slot == null) {
                    continue;
                }
                if (i == lane) {
                    if (!matchingIndices.isEmpty()) {
                        edgesAbove.add(new GraphEdge(i, lane, slot.colorIndex(), false, "PASS"));
                    }
                } else if (sha.equals(slot.commitSha())) {
                    edgesAbove.add(new GraphEdge(i, lane, slot.colorIndex(), true, "MERGE"));
                } else {
                    edgesAbove.add(new GraphEdge(i, i, slot.colorIndex(), false, "PASS"));
                }
            }

            // Collapse duplicate lanes pointing to this commit
            for (int k = matchingIndices.size() - 1; k >= 1; k--) {
                active.set(matchingIndices.get(k), null);
            }

            // Build next row's lane reservations for parents
            List<LaneSlot> nextActive = new ArrayList<>(active);
            List<GraphEdge> edgesBelow = new ArrayList<>();

            // Passing lanes (unchanged except our lane)
            for (int i = 0; i < active.size(); i++) {
                LaneSlot slot = active.get(i);
                if (slot != null && i != lane) {
                    edgesBelow.add(new GraphEdge(i, i, slot.colorIndex(), false, "PASS"));
                }
            }

            if (parents.isEmpty()) {
                nextActive.set(lane, null);
            } else {
                // First parent continues on the same lane. If another lane > this lane already targets
                // the same parent, keep both so they visibly converge onto the smaller (trunk) lane node.
                // Only branch over when an existing lane < this lane already owns the parent.
                String firstParent = parents.get(0);
                int existingFirst = indexOfSha(nextActive, firstParent, lane);
                if (existingFirst >= 0 && existingFirst < lane) {
                    edgesBelow.add(new GraphEdge(lane, existingFirst, colorIndex, false, "BRANCH"));
                    nextActive.set(lane, null);
                } else {
                    nextActive.set(lane, new LaneSlot(firstParent, colorIndex));
                    edgesBelow.add(new GraphEdge(lane, lane, colorIndex, false, "PASS"));
                }

                // Additional parents (merge commits)
                for (int p = 1; p < parents.size(); p++) {
                    String parentSha = parents.get(p);
                    int existing = indexOfSha(nextActive, parentSha, -1);
                    if (existing >= 0) {
                        int edgeColor = nextActive.get(existing).colorIndex();
                        edgesBelow.add(new GraphEdge(lane, existing, edgeColor, true, "MERGE"));
                    } else {
                        int newLane = firstEmptyOrAppend(nextActive);
                        int newColor = nextColor++ % PALETTE_SIZE;
                        setOrAppend(nextActive, newLane, new LaneSlot(parentSha, newColor));
                        edgesBelow.add(new GraphEdge(lane, newLane, newColor, true, "MERGE"));
                    }
                }
            }

            trimTrailingNulls(nextActive);

            int rowLaneCount = Math.max(Math.max(active.size(), nextActive.size()), lane + 1);
            maxLanes = Math.max(maxLanes, rowLaneCount);

            // Attach WORKTREE badges for linked worktrees pointing at this commit/branch
            CommitInfo enriched = attachWorktreeBadges(raw, headSha, wtByBranch, wtBySha);
            boolean isHead = headSha != null && headSha.equals(sha);
            boolean isMerge = parents.size() > 1;

            rows.add(new GraphRow(
                enriched,
                lane,
                colorIndex,
                rowLaneCount,
                isHead,
                isMerge,
                edgesAbove,
                edgesBelow
            ));

            active = nextActive;
        }

        return new LayoutResult(rows, maxLanes);
    }

    private static CommitInfo attachWorktreeBadges(
        CommitInfo raw,
        String headSha,
        Map<String, List<WorktreeInfo>> wtByBranch,
        Map<String, List<WorktreeInfo>> wtBySha
    ) {
        List<RefBadge> orig = raw.refs() == null ? List.of() : raw.refs();
        List<RefBadge> out = new ArrayList<>(orig);
        Set<String> seenWorktrees = new LinkedHashSet<>();

        for (RefBadge badge : orig) {
            if ("WORKTREE".equals(badge.type())) {
                seenWorktrees.add(badge.worktreePath() != null ? badge.worktreePath() : badge.name());
            }
        }

        for (RefBadge badge : orig) {
            if ("LOCAL_BRANCH".equals(badge.type())) {
                List<WorktreeInfo> wts = wtByBranch.get(badge.name());
                if (wts != null) {
                    for (WorktreeInfo wt : wts) {
                        if (seenWorktrees.add(wt.path())) {
                            out.add(new RefBadge(wt.name(), "WORKTREE", wt.path(), wt.locked()));
                        }
                    }
                }
            }
        }

        List<WorktreeInfo> detachedWts = wtBySha.get(raw.sha());
        if (detachedWts != null) {
            for (WorktreeInfo wt : detachedWts) {
                if (seenWorktrees.add(wt.path())) {
                    out.add(new RefBadge(wt.name(), "WORKTREE", wt.path(), wt.locked()));
                }
            }
        }

        // Ensure HEAD badge exists when headSha matches and no HEAD badge already present
        if (headSha != null && headSha.equals(raw.sha())) {
            boolean hasHeadBadge = out.stream().anyMatch(b -> "HEAD".equals(b.type()));
            if (!hasHeadBadge) {
                out.add(0, new RefBadge("HEAD", "HEAD", null, false));
            }
        }

        return new CommitInfo(
            raw.sha(),
            raw.shortSha(),
            raw.parentShas(),
            raw.authorName(),
            raw.authorEmail(),
            raw.authorEpochSeconds(),
            raw.subject(),
            raw.body(),
            out
        );
    }

    private static int firstEmptyOrAppend(List<LaneSlot> list) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == null) {
                return i;
            }
        }
        return list.size();
    }

    private static void setOrAppend(List<LaneSlot> list, int index, LaneSlot slot) {
        if (index < list.size()) {
            list.set(index, slot);
        } else {
            while (list.size() < index) {
                list.add(null);
            }
            list.add(slot);
        }
    }

    private static int indexOfSha(List<LaneSlot> list, String sha, int excludeIndex) {
        for (int i = 0; i < list.size(); i++) {
            if (i == excludeIndex) {
                continue;
            }
            LaneSlot slot = list.get(i);
            if (slot != null && sha.equals(slot.commitSha())) {
                return i;
            }
        }
        return -1;
    }

    private static void trimTrailingNulls(List<LaneSlot> list) {
        while (!list.isEmpty() && list.get(list.size() - 1) == null) {
            list.remove(list.size() - 1);
        }
    }

    public record LayoutResult(List<GraphRow> rows, int maxLanes) {}
}
