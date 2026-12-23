import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { gitApi } from "../api/gitApi";
import {
  BranchInfo,
  CommitDetailResponse,
  CommitInfo,
  DiffResponse,
  GraphEdge,
  GraphResponse,
  GraphRow,
  RefBadge,
} from "../types/git";
import {
  copyToClipboard,
  formatAbsoluteTime,
  formatRelativeTime,
  laneColor,
  scopeLabel,
} from "../utils/format";
import { DiffViewer } from "./DiffViewer";
import { Select, SelectOption } from "./Select";
import {
  IconCherryPick,
  IconChevronDown,
  IconChevronRight,
  IconClose,
  IconCopy,
  IconGitBranch,
  IconGitCommit,
  IconGitMerge,
  IconLock,
  IconPlus,
  IconRefresh,
  IconRestore,
  IconSearch,
  IconTag,
  IconUndo,
  IconWorktree,
} from "./Icons";
import {
  ActionRunner,
  ConfirmRequest,
  ContextMenu,
  ContextMenuItem,
  ModalRequest,
  StatusChar,
  ToastFn,
  errMsg,
  fileDir,
  fileName,
  groupFilesByResource,
  useDebounced,
} from "./shared";

/* ==================== Graph geometry ==================== */

const ROW_H = 28;
const LANE_W = 16;
const LANE_PAD = 11;

const laneX = (lane: number) => LANE_PAD + lane * LANE_W;

function edgeAbovePath(x1: number, x2: number, cy: number): string {
  if (x1 === x2) return `M${x1} 0L${x2} ${cy}`;
  const dx = x2 - x1;
  const r = Math.min(8, Math.abs(dx) * 0.5, cy - 1);
  return `M${x1} 0L${x1} ${cy - r}Q${x1} ${cy} ${x1 + Math.sign(dx) * r} ${cy}L${x2} ${cy}`;
}

function edgeBelowPath(e: GraphEdge, x1: number, x2: number, cy: number): string {
  if (x1 === x2) return `M${x1} ${cy}L${x2} ${ROW_H}`;
  if (e.merge || e.toLane > e.fromLane) {
    const dx = x2 - x1;
    const r = Math.min(8, Math.abs(dx) * 0.5, ROW_H - cy - 1);
    return `M${x1} ${cy}L${x2 - Math.sign(dx) * r} ${cy}Q${x2} ${cy} ${x2} ${cy + r}L${x2} ${ROW_H}`;
  }
  return `M${x1} ${cy}C${x1} ${ROW_H - 3},${x2} ${cy + 3},${x2} ${ROW_H}`;
}

const GraphCell: React.FC<{ row: GraphRow; width: number }> = React.memo(({ row, width }) => {
  const cy = ROW_H / 2;
  const color = laneColor(row.colorIndex);
  const cx = laneX(row.lane);

  // Merge straight vertical segments that continue across the row midpoint with the same lane & color.
  const straightAbove = new Map<number, GraphEdge>();
  row.edgesAbove.forEach((e) => {
    if (e.fromLane === e.toLane && !straightAbove.has(e.fromLane)) {
      straightAbove.set(e.fromLane, e);
    }
  });
  const mergedLanes = new Set<number>();
  const continuousPaths: React.ReactNode[] = [];
  const remainingBelow: GraphEdge[] = [];

  row.edgesBelow.forEach((e, idx) => {
    if (e.fromLane === e.toLane) {
      const above = straightAbove.get(e.fromLane);
      if (above && above.colorIndex === e.colorIndex && !mergedLanes.has(e.fromLane)) {
        mergedLanes.add(e.fromLane);
        const x = laneX(e.fromLane);
        continuousPaths.push(
          <path
            key={`m${idx}`}
            d={`M${x} 0L${x} ${ROW_H}`}
            fill="none"
            stroke={laneColor(e.colorIndex)}
            strokeWidth={1.75}
            strokeLinecap="butt"
            strokeOpacity={e.merge || above.merge ? 0.9 : 1}
          />
        );
        return;
      }
    }
    remainingBelow.push(e);
  });

  const remainingAbove = row.edgesAbove.filter(
    (e) => !(e.fromLane === e.toLane && mergedLanes.has(e.fromLane) && straightAbove.get(e.fromLane) === e)
  );

  const straightPaths: React.ReactNode[] = [...continuousPaths];
  const curvedPaths: React.ReactNode[] = [];

  const pushEdge = (e: GraphEdge, above: boolean, idx: number) => {
    const x1 = laneX(e.fromLane);
    const x2 = laneX(e.toLane);
    const d = above ? edgeAbovePath(x1, x2, cy) : edgeBelowPath(e, x1, x2, cy);
    const node = (
      <path
        key={`${above ? "a" : "b"}${idx}`}
        d={d}
        fill="none"
        stroke={laneColor(e.colorIndex)}
        strokeWidth={1.75}
        strokeLinecap="butt"
        strokeOpacity={e.merge ? 0.9 : 1}
      />
    );
    if (x1 === x2) straightPaths.push(node);
    else curvedPaths.push(node);
  };

  remainingAbove.forEach((e, i) => pushEdge(e, true, i));
  remainingBelow.forEach((e, i) => pushEdge(e, false, i));

  return (
    <svg
      className="igs-graph-svg"
      width={width}
      height={ROW_H}
      viewBox={`0 0 ${width} ${ROW_H}`}
      shapeRendering="geometricPrecision"
      aria-hidden="true"
    >
      {straightPaths}
      {curvedPaths}
      {row.head && (
        <circle cx={cx} cy={cy} r={6.5} fill="none" stroke={color} strokeWidth={1.5} strokeOpacity={0.7} />
      )}
      {row.mergeCommit ? (
        <>
          <circle cx={cx} cy={cy} r={4.25} fill="var(--igs-bg)" />
          <circle
            cx={cx}
            cy={cy}
            r={4.25}
            fill="var(--igs-row-bg, var(--igs-bg))"
            stroke={color}
            strokeWidth={1.75}
          />
          <circle cx={cx} cy={cy} r={1.6} fill={color} />
        </>
      ) : (
        <circle cx={cx} cy={cy} r={3.75} fill={color} />
      )}
    </svg>
  );
});
GraphCell.displayName = "GraphCell";

/* ==================== Ref pills ==================== */

export const RefPill: React.FC<{ badge: RefBadge }> = ({ badge }) => {
  switch (badge.type) {
    case "HEAD":
      return (
        <span className="igs-ref igs-ref-head" title="HEAD">
          Current
        </span>
      );
    case "LOCAL_BRANCH":
      return (
        <span className="igs-ref igs-ref-local" title={`Local branch ${badge.name}`}>
          <IconGitBranch size={10} />
          {badge.name}
        </span>
      );
    case "REMOTE_BRANCH":
      return (
        <span className="igs-ref igs-ref-remote" title={`Remote branch ${badge.name}`}>
          {badge.name}
        </span>
      );
    case "TAG":
      return (
        <span className="igs-ref igs-ref-tag" title={`Tag ${badge.name}`}>
          <IconTag size={10} />
          {badge.name}
        </span>
      );
    case "WORKTREE":
      return (
        <span
          className="igs-ref igs-ref-worktree"
          title={`Worktree ${badge.name}${badge.worktreePath ? ` — ${badge.worktreePath}` : ""}${
            badge.locked ? " (locked)" : ""
          }`}
        >
          <IconWorktree size={10} />
          {badge.name}
          {badge.locked && <IconLock size={9} />}
        </span>
      );
    default:
      return <span className="igs-ref igs-ref-remote">{badge.name}</span>;
  }
};

const REF_ORDER: Record<string, number> = {
  HEAD: 0,
  LOCAL_BRANCH: 1,
  WORKTREE: 2,
  REMOTE_BRANCH: 3,
  TAG: 4,
};

function sortedRefs(refs: RefBadge[]): RefBadge[] {
  return [...refs].sort((a, b) => (REF_ORDER[a.type] ?? 9) - (REF_ORDER[b.type] ?? 9));
}

/* ==================== Commit actions ==================== */

interface CommitActionHandlers {
  checkout: (c: CommitInfo) => void;
  newBranch: (c: CommitInfo) => void;
  newWorktree: (c: CommitInfo) => void;
  merge: (c: CommitInfo) => void;
  cherryPick: (c: CommitInfo) => void;
  revert: (c: CommitInfo) => void;
  tag: (c: CommitInfo) => void;
}

function localBranchOf(c: CommitInfo): string | null {
  const b = c.refs.find((r) => r.type === "LOCAL_BRANCH");
  return b ? b.name : null;
}

function mergeSourceOf(c: CommitInfo): string {
  const local = c.refs.find((r) => r.type === "LOCAL_BRANCH");
  if (local) return local.name;
  const remote = c.refs.find((r) => r.type === "REMOTE_BRANCH");
  if (remote) return remote.name;
  return c.sha;
}

/* ==================== Component ==================== */

interface CommitGraphViewProps {
  repoId: string;
  branches: BranchInfo[];
  currentBranch: string;
  /** Graph branch filter ("" = all) — controlled so the sidebar can drive it. */
  branchFilter: string;
  onBranchFilterChange: (branch: string) => void;
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onOpenModal: (req: ModalRequest) => void;
  onToast: ToastFn;
}

export const CommitGraphView: React.FC<CommitGraphViewProps> = ({
  repoId,
  branches,
  currentBranch,
  branchFilter,
  onBranchFilterChange: setBranchFilter,
  refreshToken,
  busy,
  onAction,
  onConfirm,
  onOpenModal,
  onToast,
}) => {
  const [search, setSearch] = useState("");
  const debouncedSearch = useDebounced(search.trim(), 300);

  const [graph, setGraph] = useState<GraphResponse | null>(null);
  const [graphLoading, setGraphLoading] = useState(false);
  const [graphError, setGraphError] = useState<string | null>(null);

  const [selectedSha, setSelectedSha] = useState<string | null>(null);
  const [detail, setDetail] = useState<CommitDetailResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [collapsedGroups, setCollapsedGroups] = useState<Set<string>>(new Set());

  const [selectedFile, setSelectedFile] = useState<string | null>(null);
  const [diff, setDiff] = useState<DiffResponse | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);
  const [diffError, setDiffError] = useState<string | null>(null);

  const [menu, setMenu] = useState<{ x: number; y: number; row: GraphRow } | null>(null);
  const searchRef = useRef<HTMLInputElement>(null);

  /* ---------- graph loading ---------- */
  const loadGraph = useCallback(() => {
    let cancelled = false;
    setGraphLoading(true);
    setGraphError(null);
    gitApi
      .getGraph(repoId, { branch: branchFilter, search: debouncedSearch, limit: 300 })
      .then((g) => {
        if (!cancelled) setGraph(g);
      })
      .catch((e) => {
        if (!cancelled) setGraphError(errMsg(e));
      })
      .finally(() => {
        if (!cancelled) setGraphLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, branchFilter, debouncedSearch]);

  useEffect(() => loadGraph(), [loadGraph, refreshToken]);

  // Reset selection on repo change
  useEffect(() => {
    setSelectedSha(null);
    setSearch("");
  }, [repoId]);

  /* ---------- commit detail ---------- */
  useEffect(() => {
    if (!selectedSha) {
      setDetail(null);
      setSelectedFile(null);
      return;
    }
    let cancelled = false;
    setDetailLoading(true);
    setDetailError(null);
    gitApi
      .getCommitDetail(repoId, selectedSha)
      .then((d) => {
        if (cancelled) return;
        setDetail(d);
        setSelectedFile((prev) => (prev && d.files.some((f) => f.path === prev) ? prev : null));
      })
      .catch((e) => {
        if (!cancelled) setDetailError(errMsg(e));
      })
      .finally(() => {
        if (!cancelled) setDetailLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, selectedSha, refreshToken]);

  /* ---------- file diff ---------- */
  const loadDiff = useCallback(() => {
    if (!selectedFile || !selectedSha) {
      setDiff(null);
      return () => undefined;
    }
    let cancelled = false;
    setDiffLoading(true);
    setDiffError(null);
    gitApi
      .getDiff({ repoId, path: selectedFile, commitSha: selectedSha })
      .then((d) => {
        if (!cancelled) setDiff(d);
      })
      .catch((e) => {
        if (!cancelled) {
          setDiff(null);
          setDiffError(errMsg(e));
        }
      })
      .finally(() => {
        if (!cancelled) setDiffLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, selectedFile, selectedSha]);

  useEffect(() => loadDiff(), [loadDiff]);

  /* ---------- keyboard navigation ---------- */
  const rows = graph?.rows || [];
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null;
      const typing = t && (t.tagName === "INPUT" || t.tagName === "TEXTAREA" || t.tagName === "SELECT");
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "f" && !e.shiftKey) {
        if (searchRef.current) {
          e.preventDefault();
          searchRef.current.focus();
          searchRef.current.select();
        }
        return;
      }
      if (typing || menu || document.querySelector(".igs-root .igs-modal-backdrop")) return;
      if (e.key === "ArrowDown" || e.key === "ArrowUp" || e.key === "j" || e.key === "k") {
        if (rows.length === 0) return;
        e.preventDefault();
        const idx = rows.findIndex((r) => r.commit.sha === selectedSha);
        const down = e.key === "ArrowDown" || e.key === "j";
        const next = idx < 0 ? 0 : Math.min(rows.length - 1, Math.max(0, idx + (down ? 1 : -1)));
        setSelectedSha(rows[next].commit.sha);
        const el = document.querySelector(`.igs-root [data-sha="${rows[next].commit.sha}"]`);
        el?.scrollIntoView({ block: "nearest" });
      } else if (e.key === "Escape" && selectedSha) {
        setSelectedSha(null);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [rows, selectedSha, menu]);

  /* ---------- actions ---------- */
  const handlers: CommitActionHandlers = useMemo(
    () => ({
      checkout: (c) => {
        const branch = localBranchOf(c);
        const target = branch || c.sha;
        const doIt = () =>
          onAction(`Checkout ${branch || c.shortSha}`, (force) =>
            gitApi.checkoutBranch(repoId, target, force)
          );
        if (branch) {
          doIt();
        } else {
          onConfirm({
            title: "Checkout Detached HEAD",
            message: (
              <>
                Checking out commit <span className="igs-mono">{c.shortSha}</span> directly puts the
                Gateway working tree in a <strong>detached HEAD</strong> state. Live Ignition resources
                will be rewritten to match this commit.
              </>
            ),
            confirmLabel: "Checkout commit",
            tone: "warning",
            onConfirm: () => {
              doIt();
            },
          });
        }
      },
      newBranch: (c) => onOpenModal({ kind: "newBranch", startPoint: c.sha }),
      newWorktree: (c) => onOpenModal({ kind: "newWorktree", startPoint: c.sha }),
      merge: (c) => {
        const source = mergeSourceOf(c);
        onConfirm({
          title: "Merge into current branch",
          message: (
            <>
              Merge <span>{source === c.sha ? c.shortSha : source}</span> into{" "}
              <span>{currentBranch || "HEAD"}</span>? The live Gateway tree will be
              updated and a rescan triggered.
            </>
          ),
          confirmLabel: "Merge",
          tone: "primary",
          onConfirm: () => {
            onAction(`Merge ${source === c.sha ? c.shortSha : source}`, (force) =>
              gitApi.mergeBranch(repoId, source, force)
            );
          },
        });
      },
      cherryPick: (c) =>
        onConfirm({
          title: "Cherry-pick commit",
          message: (
            <>
              Apply the changes of <span className="igs-mono">{c.shortSha}</span> “{c.subject}” onto{" "}
              <span>{currentBranch || "HEAD"}</span>?
            </>
          ),
          confirmLabel: "Cherry-Pick",
          tone: "primary",
          onConfirm: () => {
            onAction(`Cherry-pick ${c.shortSha}`, (force) => gitApi.cherryPick(repoId, c.sha, force));
          },
        }),
      revert: (c) =>
        onConfirm({
          title: "Revert commit",
          message: (
            <>
              Create a new commit that undoes <span className="igs-mono">{c.shortSha}</span> “{c.subject}”?
            </>
          ),
          confirmLabel: "Revert",
          tone: "warning",
          onConfirm: () => {
            onAction(`Revert ${c.shortSha}`, (force) => gitApi.revertCommit(repoId, c.sha, force));
          },
        }),
      tag: (c) => onOpenModal({ kind: "newTag", target: c.sha }),
    }),
    [repoId, currentBranch, onAction, onConfirm, onOpenModal]
  );

  const restoreFile = (c: CommitInfo, path: string) =>
    onConfirm({
      title: "Restore file from commit",
      message: (
        <>
          Overwrite <span>{fileName(path)}</span> in the live working tree with its version from{" "}
          <span className="igs-mono">{c.shortSha}</span> “{c.subject}”? The change shows up as uncommitted in Changes and
          Ignition rescans the resource.
        </>
      ),
      confirmLabel: "Restore file",
      tone: "warning",
      onConfirm: () => {
        onAction(`Restore ${fileName(path)}`, (force) => gitApi.restoreCommitFile(repoId, c.sha, path, force), {
          successTitle: `Restored ${fileName(path)} from ${c.shortSha}`,
        });
      },
    });

  const copySha = (sha: string) => {
    copyToClipboard(sha).then((ok) =>
      onToast(ok ? "info" : "error", ok ? "SHA copied" : "Copy failed", ok ? sha : undefined)
    );
  };

  const menuItems = (c: CommitInfo): ContextMenuItem[] => {
    const isHeadCommit = c.sha === graph?.headSha;
    return [
      { label: "Checkout", icon: <IconGitCommit size={13} />, onSelect: () => handlers.checkout(c), disabled: busy || isHeadCommit },
      { label: "New branch…", icon: <IconGitBranch size={13} />, onSelect: () => handlers.newBranch(c), disabled: busy },
      { label: "New worktree…", icon: <IconWorktree size={13} />, onSelect: () => handlers.newWorktree(c), disabled: busy },
      { label: "", separator: true },
      { label: "Merge into Current", icon: <IconGitMerge size={13} />, onSelect: () => handlers.merge(c), disabled: busy || isHeadCommit },
      { label: "Cherry-Pick", icon: <IconCherryPick size={13} />, onSelect: () => handlers.cherryPick(c), disabled: busy || isHeadCommit },
      { label: "Revert", icon: <IconUndo size={13} />, onSelect: () => handlers.revert(c), disabled: busy, danger: true },
      { label: "", separator: true },
      { label: "Create tag…", icon: <IconTag size={13} />, onSelect: () => handlers.tag(c), disabled: busy },
      { label: "Copy SHA", icon: <IconCopy size={13} />, onSelect: () => copySha(c.sha) },
    ];
  };

  /* ---------- derived ---------- */
  const maxLanes = Math.max(1, graph?.maxLanes || 1);
  const graphWidth = Math.max(56, LANE_PAD * 2 + (maxLanes - 1) * LANE_W + 4);
  const localBranches = branches.filter((b) => !b.remote);
  const remoteBranches = branches.filter((b) => b.remote);
  const branchOptions = useMemo<SelectOption[]>(() => {
    const opts: SelectOption[] = [{ value: "", label: "All branches" }];
    for (const b of localBranches) {
      opts.push({ value: b.name, label: `${b.current ? "Current: " : ""}${b.name}`, group: "Local" });
    }
    for (const b of remoteBranches) {
      opts.push({ value: b.name, label: b.name, group: "Remote" });
    }
    return opts;
  }, [localBranches, remoteBranches]);
  const selectedRow = rows.find((r) => r.commit.sha === selectedSha) || null;
  const commit = detail?.commit || selectedRow?.commit || null;
  const detailGroups = useMemo(() => groupFilesByResource(detail?.files || []), [detail]);

  const toggleGroup = (key: string) =>
    setCollapsedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });

  return (
    <div className="igs-workspace">
      {/* Toolbar */}
      <div className="igs-toolbar">
        <div className="igs-toolbar-group">
          <Select
            size="sm"
            aria-label="Filter by branch"
            value={branchFilter}
            onChange={setBranchFilter}
            options={branchOptions}
            style={{ minWidth: 140, maxWidth: 220 }}
          />
          <div className="igs-search-box">
            <IconSearch size={13} />
            <input
              ref={searchRef}
              className="igs-input igs-input-sm"
              placeholder="Search commits…  Ctrl+F"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              aria-label="Search commits"
            />
          </div>
          {search && (
            <button
              type="button"
              className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
              onClick={() => setSearch("")}
              aria-label="Clear search"
              title="Clear search"
            >
              <IconClose size={12} />
            </button>
          )}
          {graphLoading && <IconRefresh size={13} className="igs-spin" />}
        </div>
        <div className="igs-toolbar-group">
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-sm"
            disabled={busy}
            onClick={() => onOpenModal({ kind: "newBranch" })}
            title="New branch (Alt+B)"
          >
            <IconPlus size={12} /> Branch
          </button>
          <button
            type="button"
            className="igs-btn igs-btn-ghost igs-btn-sm"
            disabled={busy}
            onClick={() => onOpenModal({ kind: "newWorktree" })}
            title="New linked worktree (Alt+W)"
          >
            <IconPlus size={12} /> Worktree
          </button>
          <span className="igs-toolbar-count" title="Commits shown">
            {graph ? `${graph.rows.length}${graph.totalCommits > graph.rows.length ? ` / ${graph.totalCommits}` : ""}` : "—"} commits
          </span>
        </div>
      </div>

      <div className={`igs-split ${selectedSha ? "has-inspector" : ""}`}>
        {/* Graph table */}
        <div className="igs-pane-left">
          <div
            className="igs-scroll"
            style={{ ["--igs-graph-col-w" as string]: `${graphWidth}px` } as React.CSSProperties}
          >
            <div className="igs-graph-header">
              <span>Graph</span>
              <span>Description</span>
              <span>Author</span>
              <span>Date</span>
              <span style={{ textAlign: "right" }}>Commit</span>
            </div>

            {graphError ? (
              <div className="igs-empty-pane" style={{ minHeight: 220 }}>
                <span style={{ color: "var(--igs-danger)" }}>Failed to load commit graph</span>
                <span style={{ fontSize: 11.5 }}>
                  {graphError}
                </span>
                <button type="button" className="igs-btn igs-btn-sm" onClick={() => loadGraph()}>
                  <IconRefresh size={12} /> Retry
                </button>
              </div>
            ) : !graph && graphLoading ? (
              <div className="igs-empty-pane" style={{ minHeight: 220 }}>
                <IconRefresh size={18} className="igs-spin" />
                <span>Building commit graph…</span>
              </div>
            ) : rows.length === 0 ? (
              <div className="igs-empty-pane" style={{ minHeight: 220 }}>
                <IconGitCommit size={22} />
                <span>{debouncedSearch || branchFilter ? "No commits match the current filter." : "No commits yet."}</span>
              </div>
            ) : (
              rows.map((row) => {
                const c = row.commit;
                const selected = c.sha === selectedSha;
                return (
                  <div
                    key={c.sha}
                    data-sha={c.sha}
                    className={`igs-graph-row ${selected ? "is-selected" : ""} ${row.head ? "is-head" : ""}`}
                    onClick={() => setSelectedSha(selected ? null : c.sha)}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      setSelectedSha(c.sha);
                      setMenu({ x: e.clientX, y: e.clientY, row });
                    }}
                    title={c.subject}
                  >
                    <div className="igs-graph-svg-cell">
                      <GraphCell row={row} width={graphWidth} />
                    </div>
                    <div className="igs-graph-desc">
                      {c.refs.length > 0 && (
                        <span className="igs-ref-list">
                          {sortedRefs(c.refs).map((r) => (
                            <RefPill key={`${r.type}:${r.name}`} badge={r} />
                          ))}
                        </span>
                      )}
                      <span className="igs-graph-subject">{c.subject}</span>
                    </div>
                    <span className="igs-graph-author" title={c.authorEmail}>
                      {c.authorName}
                    </span>
                    <span className="igs-graph-date" title={formatAbsoluteTime(c.authorEpochSeconds)}>
                      {formatRelativeTime(c.authorEpochSeconds)}
                    </span>
                    <span className="igs-graph-sha igs-mono">{c.shortSha}</span>
                  </div>
                );
              })
            )}
          </div>
        </div>

        {/* Commit inspector */}
        {selectedSha && (
          <aside className="igs-pane-right" aria-label="Commit inspector">
            <div className="igs-inspector-header">
              <div className="igs-inspector-top">
                <h3 className="igs-inspector-subject">{commit?.subject || selectedSha}</h3>
                <button
                  type="button"
                  className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
                  onClick={() => setSelectedSha(null)}
                  aria-label="Close commit inspector"
                  title="Close (Esc)"
                >
                  <IconClose size={13} />
                </button>
              </div>
              {commit && commit.refs.length > 0 && (
                <div className="igs-ref-list" style={{ maxWidth: "100%", flexWrap: "wrap", marginBottom: 6 }}>
                  {sortedRefs(commit.refs).map((r) => (
                    <RefPill key={`${r.type}:${r.name}`} badge={r} />
                  ))}
                </div>
              )}
              {commit?.body && <div className="igs-inspector-body">{commit.body}</div>}
              {commit && (
                <div className="igs-inspector-meta">
                  <span title={commit.authorEmail}>
                    <strong style={{ color: "var(--igs-text)" }}>{commit.authorName}</strong>{" "}
                    &lt;{commit.authorEmail}&gt;
                  </span>
                  <span title={formatRelativeTime(commit.authorEpochSeconds)}>
                    {formatAbsoluteTime(commit.authorEpochSeconds)}
                  </span>
                  <button
                    type="button"
                    className="igs-sha-chip igs-mono"
                    onClick={() => copySha(commit.sha)}
                    title="Copy full SHA"
                  >
                    <IconCopy size={11} />
                    {commit.sha.slice(0, 7)}
                  </button>
                  {commit.parentShas.length > 0 && (
                    <span style={{ display: "inline-flex", alignItems: "center", gap: 4 }}>
                      {commit.parentShas.length > 1 ? "Parents" : "Parent"}
                      {commit.parentShas.map((p) => (
                        <button
                          key={p}
                          type="button"
                          className="igs-sha-chip igs-mono"
                          onClick={() => setSelectedSha(p)}
                          title={`Jump to parent ${p}`}
                        >
                          {p.slice(0, 7)}
                        </button>
                      ))}
                    </span>
                  )}
                  {detail && (
                    <span className="igs-diff-stats">
                      <span className="igs-stat-add">+{detail.additions}</span>
                      <span className="igs-stat-del">−{detail.deletions}</span>
                      <span style={{ color: "var(--igs-text-dim)", fontWeight: 500 }}>
                        {detail.files.length} file{detail.files.length === 1 ? "" : "s"}
                      </span>
                    </span>
                  )}
                </div>
              )}
              {commit && (
                <div className="igs-inspector-actions">
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy || commit.sha === graph?.headSha} onClick={() => handlers.checkout(commit)}>
                    <IconGitCommit size={12} /> Checkout
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy} onClick={() => handlers.newBranch(commit)}>
                    <IconGitBranch size={12} /> New branch
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy} onClick={() => handlers.newWorktree(commit)}>
                    <IconWorktree size={12} /> New worktree
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy || commit.sha === graph?.headSha} onClick={() => handlers.merge(commit)}>
                    <IconGitMerge size={12} /> Merge
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy || commit.sha === graph?.headSha} onClick={() => handlers.cherryPick(commit)}>
                    <IconCherryPick size={12} /> Cherry-Pick
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy} onClick={() => handlers.revert(commit)}>
                    <IconUndo size={12} /> Revert
                  </button>
                  <button type="button" className="igs-btn igs-btn-sm" disabled={busy} onClick={() => handlers.tag(commit)}>
                    <IconTag size={12} /> Tag
                  </button>
                </div>
              )}
            </div>

            <div className="igs-inspector-files">
              <div className="igs-section-header">
                <span>Changed resources</span>
                {detailLoading && <IconRefresh size={12} className="igs-spin" />}
              </div>
              {detailError ? (
                <div className="igs-empty-pane" style={{ padding: 16 }}>
                  <span style={{ color: "var(--igs-danger)" }}>{detailError}</span>
                </div>
              ) : detail && detail.files.length === 0 ? (
                <div className="igs-empty-pane" style={{ padding: 16 }}>
                  No file changes in this commit.
                </div>
              ) : (
                detailGroups.map((g) => {
                  const collapsed = collapsedGroups.has(g.key);
                  return (
                    <div key={g.key} className="igs-group">
                      <div className="igs-group-header" onClick={() => toggleGroup(g.key)}>
                        <div className="igs-group-title">
                          {collapsed ? <IconChevronRight size={12} /> : <IconChevronDown size={12} />}
                          <span className="igs-cat-pill">{g.category}</span>
                          <span className="igs-group-name" title={g.key}>
                            {g.displayName}
                          </span>
                          <span className="igs-scope-pill">{scopeLabel(g.scope)}</span>
                        </div>
                        <span style={{ fontSize: 11, color: "var(--igs-text-dim)" }}>{g.files.length}</span>
                      </div>
                      {!collapsed &&
                        g.files.map((f) => (
                          <div
                            key={f.path}
                            className={`igs-file-row ${selectedFile === f.path ? "is-selected" : ""}`}
                            onClick={() => setSelectedFile(selectedFile === f.path ? null : f.path)}
                            title={f.path}
                          >
                            <span className="igs-file-path igs-mono">
                              {fileName(f.path)}
                              <span style={{ color: "var(--igs-text-dim)", marginLeft: 6 }}>{fileDir(f.path)}</span>
                            </span>
                            {f.metadataOnly && <span className="igs-scope-pill">meta</span>}
                            {commit && f.status !== "DELETED" && (
                              <span className="igs-row-actions" onClick={(e) => e.stopPropagation()}>
                                <button
                                  type="button"
                                  className="igs-btn igs-btn-ghost igs-btn-xs"
                                  disabled={busy}
                                  onClick={() => restoreFile(commit, f.path)}
                                  title={`Restore this file to its ${commit.shortSha} version in the live working tree`}
                                  aria-label={`Restore ${f.path} from ${commit.shortSha}`}
                                >
                                  <IconRestore size={11} /> Restore
                                </button>
                              </span>
                            )}
                            <StatusChar status={f.status} />
                          </div>
                        ))}
                    </div>
                  );
                })
              )}
            </div>

            <div className="igs-inspector-diff">
              <DiffViewer
                diff={diff}
                loading={diffLoading}
                error={diffError}
                emptyMessage="Click a changed file to view its diff."
                contextLabel={commit ? `Commit ${commit.shortSha}` : undefined}
                onClose={selectedFile ? () => setSelectedFile(null) : undefined}
                onRetry={() => loadDiff()}
                onLoadSemanticDiff={
                  selectedFile && selectedSha
                    ? () => gitApi.getSemanticDiff({ repoId, path: selectedFile, commitSha: selectedSha })
                    : undefined
                }
              />
            </div>
          </aside>
        )}
      </div>

      {menu && (
        <ContextMenu
          x={menu.x}
          y={menu.y}
          title={`${menu.row.commit.shortSha} · ${menu.row.commit.subject.slice(0, 40)}`}
          items={menuItems(menu.row.commit)}
          onClose={() => setMenu(null)}
        />
      )}
    </div>
  );
};
