import React, { useEffect, useState } from "react";
import {
  ActiveView,
  AgentWorktreeInfo,
  BranchInfo,
  OverviewResponse,
  StatusResponse,
} from "../types/git";
import {
  IconAlert,
  IconUsers,
  IconArrowUp,
  IconArrowDown,
  IconCheck,
  IconChevronDown,
  IconChevronRight,
  IconGitBranch,
  IconLock,
  IconPlug,
  IconPlus,
  IconRefresh,
  IconWorktree,
} from "./Icons";
import { AgentBadge, AgentStatusPill, agentNameOf, agentTaskOf, changedCountOf } from "./shared";

const COLLAPSE_KEY = "igs-sidebar-sections";

function readCollapsed(): Record<string, boolean> {
  try {
    const raw = window.localStorage.getItem(COLLAPSE_KEY);
    return raw ? (JSON.parse(raw) as Record<string, boolean>) : { remotes: true };
  } catch {
    return { remotes: true };
  }
}

interface SidebarProps {
  overview: OverviewResponse | null;
  status: StatusResponse | null;
  branches: BranchInfo[];
  agentWorktrees: AgentWorktreeInfo[];
  agentLoading: boolean;
  view: ActiveView;
  selectedWorktreePath: string | null;
  graphBranch: string;
  busy: boolean;
  /** Unresolved merge-conflict files (0 when none / no merge). */
  conflictCount: number;
  /** A merge is in progress (possibly with every conflict already resolved). */
  merging: boolean;
  onOpenConflicts: () => void;
  onOpenChanges: () => void;
  onOpenWorktree: (path: string) => void;
  onFilterBranch: (name: string) => void;
  onClaim: () => void;
  onConnectAgent: () => void;
  onNewBranch: () => void;
  onSwitchBranch: (branch: BranchInfo) => void;
  /** Commits staged changes, or stages everything first when nothing is staged. */
  onQuickCommit: (message: string) => Promise<boolean>;
}

export const Sidebar: React.FC<SidebarProps> = ({
  overview,
  status,
  branches,
  agentWorktrees,
  agentLoading,
  view,
  selectedWorktreePath,
  graphBranch,
  busy,
  conflictCount,
  merging,
  onOpenConflicts,
  onOpenChanges,
  onOpenWorktree,
  onFilterBranch,
  onClaim,
  onConnectAgent,
  onNewBranch,
  onSwitchBranch,
  onQuickCommit,
}) => {
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>(readCollapsed);
  const [message, setMessage] = useState("");

  useEffect(() => {
    try {
      window.localStorage.setItem(COLLAPSE_KEY, JSON.stringify(collapsed));
    } catch {
      // storage unavailable
    }
  }, [collapsed]);

  const toggle = (id: string) => setCollapsed((prev) => ({ ...prev, [id]: !prev[id] }));

  const changedCount = status ? status.files.length + (status.hiddenMetadataCount || 0) : 0;
  const stagedCount = status ? status.files.filter((f) => f.staged).length : 0;
  const dirty = changedCount > 0;

  const local = branches.filter((b) => !b.remote);
  const remote = branches.filter((b) => b.remote);

  const submitCommit = async () => {
    const msg = message.trim();
    if (!msg || busy) return;
    if (await onQuickCommit(msg)) setMessage("");
  };

  const engine = overview?.engine;
  const engineLabel = engine
    ? engine.engineType === "NATIVE_CLI"
      ? `Git ${engine.gitVersion || "CLI"}`
      : `JGit ${engine.gitVersion || "embedded"}`
    : "—";
  const designers = overview?.activeDesigners?.length ?? status?.activeDesignerCount ?? 0;

  const sectionHeader = (id: string, title: string, count: number | null, actions?: React.ReactNode) => (
    <div className="igs-sb-section-head">
      <button type="button" className="igs-sb-section-toggle" onClick={() => toggle(id)} aria-expanded={!collapsed[id]}>
        {collapsed[id] ? <IconChevronRight size={11} /> : <IconChevronDown size={11} />}
        <span>{title}</span>
        {count !== null && <span className="igs-sb-count">{count}</span>}
      </button>
      {actions && <span className="igs-sb-section-actions">{actions}</span>}
    </div>
  );

  return (
    <nav className="igs-sidebar" aria-label="Repository navigation">
      <div className="igs-sb-scroll">
        {/* ---------- Merge conflicts ---------- */}
        {(conflictCount > 0 || merging) && (
          <button
            type="button"
            className={`igs-sb-conflict-banner ${conflictCount > 0 ? "is-open" : "is-ready"} ${view === "conflicts" ? "is-active" : ""}`}
            onClick={onOpenConflicts}
            title="Open the visual merge conflict resolver"
          >
            {conflictCount > 0 ? (
              <>
                <span className="igs-sb-conflict-icon"><IconAlert size={16} /></span>
                <span className="igs-sb-conflict-text">
                  {conflictCount} merge conflict{conflictCount === 1 ? "" : "s"}
                </span>
                <span className="igs-sb-conflict-cta">Resolve <IconChevronRight size={12} /></span>
              </>
            ) : (
              <>
                <span className="igs-sb-conflict-icon">
                  <IconCheck size={12} />
                </span>
                <span className="igs-sb-conflict-text">Conflicts resolved</span>
                <span className="igs-sb-conflict-cta">Complete <IconChevronRight size={12} /></span>
              </>
            )}
          </button>
        )}

        {/* ---------- Working tree ---------- */}
        <div className={`igs-sb-wt-card ${view === "changes" ? "is-active" : ""}`}>
          <button type="button" className="igs-sb-wt-row" onClick={onOpenChanges} title="Open Changes & Diff (Alt+2)">
            <IconGitBranch size={13} />
            <span className="igs-sb-wt-title">Working tree</span>
            {!status ? (
              <IconRefresh size={11} className="igs-spin" />
            ) : dirty ? (
              <span className="igs-sb-dirty">{changedCount} changed</span>
            ) : (
              <span className="igs-sb-clean">
                <IconCheck size={11} /> Clean
              </span>
            )}
          </button>
          {dirty && (
            <div className="igs-quick-commit">
              <textarea
                className="igs-textarea"
                rows={2}
                placeholder="Commit message…"
                value={message}
                onChange={(e) => setMessage(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
                    e.preventDefault();
                    submitCommit();
                  }
                }}
                aria-label="Quick commit message"
              />
              <div className="igs-quick-commit-foot">
                <span className="igs-quick-commit-hint">
                  {stagedCount > 0 ? `${stagedCount} staged` : `Stage all ${changedCount}`}
                </span>
                <button
                  type="button"
                  className="igs-btn igs-btn-primary igs-btn-sm"
                  disabled={busy || !message.trim()}
                  title="Commit (Ctrl+Enter)"
                  onClick={submitCommit}
                >
                  <IconCheck size={12} /> Commit
                </button>
              </div>
            </div>
          )}
        </div>

        {/* ---------- Agent worktrees ---------- */}
        <section className="igs-sb-section">
          {sectionHeader(
            "agents",
            "Agent worktrees",
            agentWorktrees.length,
            <>
              {agentLoading && <IconRefresh size={11} className="igs-spin" />}
              <button
                type="button"
                className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-xs"
                onClick={onConnectAgent}
                title="Connect an AI agent (MCP setup)"
                aria-label="Connect an AI agent"
              >
                <IconPlug size={12} />
              </button>
              <button type="button" className="igs-btn igs-btn-ghost igs-btn-xs" onClick={onClaim} disabled={busy} title="Claim a worktree for an agent task">
                <IconPlus size={11} /> Claim
              </button>
            </>
          )}
          {!collapsed.agents &&
            (agentWorktrees.length === 0 ? (
              <div className="igs-sb-empty">
                {agentLoading ? "Loading worktrees…" : "No agent worktrees yet."}
              </div>
            ) : (
              <ul className="igs-sb-list">
                {agentWorktrees.map((a) => {
                  const wt = a.worktree;
                  const n = changedCountOf(a);
                  const active = view === "worktree-review" && selectedWorktreePath === wt.path;
                  return (
                    <li key={wt.path}>
                      <button
                        type="button"
                        className={`igs-agent-item ${active ? "is-active" : ""}`}
                        onClick={() => onOpenWorktree(wt.path)}
                        title={`${agentTaskOf(a)}\n${wt.branch || wt.shortSha}\n${wt.path}\n${n} changed, ${a.aheadOfBase} ahead`}
                      >
                        <span className="igs-agent-item-top">
                          <AgentBadge name={agentNameOf(a)} />
                          <AgentStatusPill status={a.meta?.status} />
                          {wt.locked && (
                            <span className="igs-agent-item-icon" title={wt.lockReason || "Locked"}>
                              <IconLock size={10} />
                            </span>
                          )}
                          {a.hasConflictsWithLive && (
                            <span className="igs-agent-item-icon is-warn" title="Overlaps uncommitted live changes">
                              <IconAlert size={11} />
                            </span>
                          )}
                        </span>
                        <span className="igs-agent-item-task igs-truncate">{agentTaskOf(a)}</span>
                      </button>
                    </li>
                  );
                })}
              </ul>
            ))}
        </section>

        {/* ---------- Branches ---------- */}
        <section className="igs-sb-section">
          {sectionHeader(
            "branches",
            "Branches",
            local.length,
            <button type="button" className="igs-btn igs-btn-ghost igs-btn-xs" onClick={onNewBranch} disabled={busy} title="New branch (Alt+B)">
              <IconPlus size={11} /> New
            </button>
          )}
          {!collapsed.branches && (
            <ul className="igs-sb-list">
              {local.map((b) => {
                const inWorktree = !!b.checkedOutWorktreePath && !b.current;
                return (
                  <li key={b.fullName} className={`igs-branch-row ${graphBranch === b.name ? "is-filtered" : ""} ${b.current ? "is-current" : ""}`}>
                    <button
                      type="button"
                      className="igs-branch-name"
                      onClick={() => onFilterBranch(graphBranch === b.name ? "" : b.name)}
                      title={`${b.name} — ${b.lastCommitSubject}\nClick to filter the commit graph`}
                    >
                      <span className="igs-branch-dot" aria-hidden="true" />
                      <span className="igs-truncate">{b.name}</span>
                      {inWorktree && (
                        <span className="igs-branch-wt" title={`Checked out in ${b.checkedOutWorktreePath}`}>
                          <IconWorktree size={11} />
                        </span>
                      )}
                    </button>
                    <span className="igs-branch-ab">
                      {b.ahead > 0 && <span><IconArrowUp size={12} />{b.ahead}</span>}
                      {b.behind > 0 && <span><IconArrowDown size={12} />{b.behind}</span>}
                    </span>
                    {!b.current && (
                      <button
                        type="button"
                        className="igs-btn igs-btn-xs igs-branch-switch"
                        disabled={busy || inWorktree}
                        onClick={() => onSwitchBranch(b)}
                        title={inWorktree ? "Checked out in a linked worktree" : `Checkout ${b.name} on the live Gateway`}
                      >
                        Switch
                      </button>
                    )}
                  </li>
                );
              })}
              {remote.length > 0 && (
                <li className="igs-sb-subgroup">
                  <button type="button" className="igs-sb-subgroup-toggle" onClick={() => toggle("remotes")} aria-expanded={!collapsed.remotes}>
                    {collapsed.remotes ? <IconChevronRight size={11} /> : <IconChevronDown size={11} />}
                    Remotes <span className="igs-sb-count">{remote.length}</span>
                  </button>
                  {!collapsed.remotes && (
                    <ul className="igs-sb-list">
                      {remote.map((b) => (
                        <li key={b.fullName} className={`igs-branch-row is-remote ${graphBranch === b.name ? "is-filtered" : ""}`}>
                          <button
                            type="button"
                            className="igs-branch-name"
                            onClick={() => onFilterBranch(graphBranch === b.name ? "" : b.name)}
                            title={`${b.name} — ${b.lastCommitSubject}`}
                          >
                            <span className="igs-branch-dot" />
                            <span className="igs-truncate">{b.name}</span>
                          </button>
                        </li>
                      ))}
                    </ul>
                  )}
                </li>
              )}
            </ul>
          )}
        </section>
      </div>

      <footer className="igs-sb-footer" title={[engineLabel, overview?.activeDeploymentMode, engine?.notes].filter(Boolean).join("\n")}>
        <IconUsers size={15} />
        <span className={designers > 0 ? "igs-sb-designers" : undefined}>
          {designers} Designer{designers === 1 ? "" : "s"} connected
        </span>
        {overview?.protectedMode && <span className="igs-sb-protected"><IconLock size={13} /> Protected</span>}
      </footer>
    </nav>
  );
};
