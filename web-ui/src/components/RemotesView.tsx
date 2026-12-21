import React, { useEffect, useState } from "react";
import { gitApi } from "../api/gitApi";
import { BranchInfo, OverviewResponse, RemoteInfo, RepoSummary, StatusResponse } from "../types/git";
import {
  IconAlert,
  IconArrowDown,
  IconArrowUp,
  IconCheck,
  IconCloudSync,
  IconGitBranch,
  IconLock,
  IconPlus,
  IconRefresh,
  IconShield,
  IconSpark,
  IconTerminal,
  IconTrash,
  IconUsers,
} from "./Icons";
import { ActionRunner, ConfirmRequest, ModalRequest, errMsg } from "./shared";
import { SshKeysCard } from "./SshKeysCard";

interface RemotesViewProps {
  repoId: string;
  overview: OverviewResponse | null;
  activeRepo: RepoSummary | null;
  status: StatusResponse | null;
  branches: BranchInfo[];
  refreshToken: number;
  busy: boolean;
  onAction: ActionRunner;
  onConfirm: (req: ConfirmRequest) => void;
  onOpenModal: (req: ModalRequest) => void;
  onRescan: () => void;
  /** Extra cards rendered after the Sync card (e.g. stashes). */
  children?: React.ReactNode;
}

/** Remotes, branch sync, Designer sessions and environment/safety — rendered inside the Sync modal. */
export const RemotesView: React.FC<RemotesViewProps> = ({
  repoId,
  overview,
  activeRepo,
  status,
  branches,
  refreshToken,
  busy,
  onAction,
  onConfirm,
  onOpenModal,
  onRescan,
  children,
}) => {
  const [remotes, setRemotes] = useState<RemoteInfo[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [syncRemote, setSyncRemote] = useState("");
  const [syncBranch, setSyncBranch] = useState("");
  const [setUpstream, setSetUpstream] = useState(false);
  const [forceLease, setForceLease] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    gitApi
      .getRemotes(repoId)
      .then((r) => {
        if (!cancelled) setRemotes(r);
      })
      .catch((e) => {
        if (!cancelled) setError(errMsg(e));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [repoId, refreshToken]);

  const currentBranch = status?.branch || activeRepo?.branch || "";
  const upstream = status?.upstream || null;
  const localBranches = branches.filter((b) => !b.remote);

  // Default sync selections
  useEffect(() => {
    if (remotes.length > 0 && !remotes.some((r) => r.name === syncRemote)) {
      const origin = remotes.find((r) => r.name === "origin");
      setSyncRemote((origin || remotes[0]).name);
    }
    if (remotes.length === 0 && syncRemote) setSyncRemote("");
  }, [remotes, syncRemote]);

  useEffect(() => {
    setSyncBranch(currentBranch);
  }, [currentBranch, repoId]);

  useEffect(() => {
    // Suggest --set-upstream when the branch has no tracking branch yet.
    setSetUpstream(!upstream);
  }, [upstream, repoId]);

  const branchInfo = branches.find((b) => !b.remote && b.name === syncBranch);
  const ahead = branchInfo ? branchInfo.ahead : status?.ahead ?? 0;
  const behind = branchInfo ? branchInfo.behind : status?.behind ?? 0;

  const doFetch = (remote?: string) =>
    onAction(`Fetch ${remote || "all remotes"}`, () => gitApi.fetchRemote(repoId, remote), {
      successTitle: `Fetched ${remote || "all remotes"}`,
    });

  const doPull = () =>
    onAction(`Pull ${syncRemote}/${syncBranch}`, (force) => gitApi.pullRemote(repoId, syncRemote, syncBranch, force), {
      successTitle: `Pulled ${syncBranch} from ${syncRemote}`,
    });

  const runPush = () =>
    onAction(
      `Push ${syncBranch} → ${syncRemote}`,
      (force) => gitApi.pushRemote(repoId, syncRemote, syncBranch, forceLease || force, setUpstream),
      { successTitle: `Pushed ${syncBranch} to ${syncRemote}` }
    );

  const doPush = () => {
    if (forceLease) {
      onConfirm({
        title: "Force Push (with lease)",
        message: (
          <>
            Force-push <span className="igs-mono">{syncBranch}</span> to{" "}
            <span className="igs-mono">{syncRemote}</span> using <span className="igs-mono">--force-with-lease</span>?
            Remote commits not present locally will be overwritten if nobody else pushed since your last fetch.
          </>
        ),
        confirmLabel: "Force Push",
        tone: "danger",
        onConfirm: () => {
          runPush();
        },
      });
    } else {
      runPush();
    }
  };

  const doRemove = (r: RemoteInfo) =>
    onConfirm({
      title: "Remove Remote",
      message: (
        <>
          Remove remote <strong>{r.name}</strong> (<span className="igs-mono">{r.fetchUrl}</span>)?
          {r.hasStoredCredential && " Its stored credential will also be deleted from the Gateway."}
        </>
      ),
      confirmLabel: "Remove Remote",
      tone: "danger",
      onConfirm: () => {
        onAction(`Remove remote ${r.name}`, () => gitApi.removeRemote(repoId, r.name));
      },
    });

  const designers = overview?.activeDesigners || [];
  const engine = overview?.engine;
  const hasGitignore = status?.hasGitignore ?? activeRepo?.hasGitignore ?? false;
  const sensitiveTracked = activeRepo?.hasSensitiveTracked ?? false;

  return (
    <div className="igs-sync-stack">
        {/* Remotes */}
        <div className="igs-card">
          <div className="igs-card-header">
            <div>
              <h3 className="igs-card-title">
                <IconCloudSync size={16} /> Remotes
                {loading && <IconRefresh size={12} className="igs-spin" />}
              </h3>
              <div className="igs-card-subtitle">
                Credentials are stored encrypted on the Gateway and never sent back to the browser.
              </div>
            </div>
            <div style={{ display: "flex", gap: 6 }}>
              <button
                type="button"
                className="igs-btn igs-btn-sm"
                disabled={busy || remotes.length === 0}
                onClick={() => doFetch()}
              >
                <IconCloudSync size={12} /> Fetch All
              </button>
              <button
                type="button"
                className="igs-btn igs-btn-primary igs-btn-sm"
                disabled={busy}
                onClick={() => onOpenModal({ kind: "addRemote", existingNames: remotes.map((r) => r.name) })}
              >
                <IconPlus size={12} /> Add Remote
              </button>
            </div>
          </div>
          {error ? (
            <div className="igs-card-body" style={{ color: "var(--igs-danger)" }}>
              {error}
            </div>
          ) : remotes.length === 0 ? (
            <div className="igs-card-body" style={{ color: "var(--igs-text-dim)", textAlign: "center", padding: 22 }}>
              {loading ? "Loading remotes…" : "No remotes configured. Add one (GitHub, GitLab, Azure DevOps, Gitea…) to sync this Gateway."}
            </div>
          ) : (
            <table className="igs-list-table">
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Fetch URL</th>
                  <th>Push URL</th>
                  <th>Credential</th>
                  <th style={{ textAlign: "right" }}>Actions</th>
                </tr>
              </thead>
              <tbody>
                {remotes.map((r) => (
                  <tr key={r.name}>
                    <td>
                      <strong className="igs-mono">{r.name}</strong>
                    </td>
                    <td className="igs-mono" style={{ fontSize: 11.5, color: "var(--igs-text-muted)", wordBreak: "break-all" }}>
                      {r.fetchUrl}
                    </td>
                    <td className="igs-mono" style={{ fontSize: 11.5, color: "var(--igs-text-muted)", wordBreak: "break-all" }}>
                      {r.pushUrl === r.fetchUrl ? <span style={{ color: "var(--igs-text-dim)" }}>same</span> : r.pushUrl}
                    </td>
                    <td>
                      {r.hasStoredCredential ? (
                        <span className="igs-pill igs-pill-success" style={{ height: 20 }}>
                          <IconLock size={11} /> {r.username || "token"} stored
                        </span>
                      ) : (
                        <span className="igs-pill" style={{ height: 20 }}>
                          none
                        </span>
                      )}
                    </td>
                    <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                      <span style={{ display: "inline-flex", gap: 4 }}>
                        <button type="button" className="igs-btn igs-btn-sm" disabled={busy} onClick={() => doFetch(r.name)}>
                          <IconCloudSync size={12} /> Fetch
                        </button>
                        <button
                          type="button"
                          className="igs-btn igs-btn-danger igs-btn-sm igs-btn-icon"
                          disabled={busy}
                          onClick={() => doRemove(r)}
                          aria-label={`Remove remote ${r.name}`}
                          title="Remove remote"
                        >
                          <IconTrash size={12} />
                        </button>
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>

        {/* SSH keys */}
        <SshKeysCard refreshToken={refreshToken} busy={busy} onAction={onAction} onConfirm={onConfirm} />

        {/* Sync */}
        <div className="igs-card">
          <div className="igs-card-header">
            <h3 className="igs-card-title">
              <IconGitBranch size={16} /> Sync Branch
            </h3>
            <span style={{ display: "inline-flex", gap: 6, alignItems: "center", fontSize: 12 }}>
              <span style={{ color: "var(--igs-text-muted)" }}>Upstream</span>
              <span className="igs-mono">{upstream || "— none —"}</span>
              {ahead > 0 && <span className="igs-pill igs-pill-accent" style={{ height: 19 }}>↑{ahead} to push</span>}
              {behind > 0 && <span className="igs-pill igs-pill-warning" style={{ height: 19 }}>↓{behind} to pull</span>}
              {ahead === 0 && behind === 0 && upstream && (
                <span className="igs-pill igs-pill-success" style={{ height: 19 }}>
                  <IconCheck size={11} /> in sync
                </span>
              )}
            </span>
          </div>
          <div className="igs-card-body" style={{ display: "flex", flexWrap: "wrap", alignItems: "flex-end", gap: 12 }}>
            <div className="igs-field">
              <label htmlFor="igs-sync-remote">Remote</label>
              <select
                id="igs-sync-remote"
                className="igs-select"
                style={{ minWidth: 140 }}
                value={syncRemote}
                onChange={(e) => setSyncRemote(e.target.value)}
                disabled={remotes.length === 0}
              >
                {remotes.length === 0 && <option value="">(no remotes)</option>}
                {remotes.map((r) => (
                  <option key={r.name} value={r.name}>
                    {r.name}
                  </option>
                ))}
              </select>
            </div>
            <div className="igs-field">
              <label htmlFor="igs-sync-branch">Branch</label>
              <select
                id="igs-sync-branch"
                className="igs-select igs-mono"
                style={{ minWidth: 190 }}
                value={syncBranch}
                onChange={(e) => setSyncBranch(e.target.value)}
              >
                {!localBranches.some((b) => b.name === syncBranch) && syncBranch && (
                  <option value={syncBranch}>{syncBranch}</option>
                )}
                {localBranches.map((b) => (
                  <option key={b.fullName} value={b.name}>
                    {b.name}
                    {b.current ? " (current)" : ""}
                  </option>
                ))}
              </select>
            </div>
            <div style={{ display: "flex", flexDirection: "column", gap: 6, paddingBottom: 2 }}>
              <label className="igs-checkbox-label">
                <input type="checkbox" checked={setUpstream} onChange={(e) => setSetUpstream(e.target.checked)} />
                Set upstream (<span className="igs-mono">-u</span>)
              </label>
              <label className="igs-checkbox-label">
                <input type="checkbox" checked={forceLease} onChange={(e) => setForceLease(e.target.checked)} />
                <span style={{ color: forceLease ? "var(--igs-amber)" : undefined }}>
                  Force with lease
                </span>
              </label>
            </div>
            <div style={{ display: "flex", gap: 6, marginLeft: "auto" }}>
              <button type="button" className="igs-btn" disabled={busy || !syncRemote} onClick={() => doFetch(syncRemote)}>
                <IconCloudSync size={13} /> Fetch
              </button>
              <button type="button" className="igs-btn" disabled={busy || !syncRemote || !syncBranch} onClick={doPull}>
                <IconArrowDown size={13} /> Pull
              </button>
              <button
                type="button"
                className={`igs-btn ${forceLease ? "igs-btn-warning" : "igs-btn-primary"}`}
                disabled={busy || !syncRemote || !syncBranch}
                onClick={doPush}
              >
                <IconArrowUp size={13} /> {forceLease ? "Force Push" : "Push"}
              </button>
            </div>
          </div>
        </div>

        {children}

        <div className="igs-grid-2">
          {/* Designers */}
          <div className="igs-card" id="igs-designers-card">
            <div className="igs-card-header">
              <h3 className="igs-card-title">
                <span style={{ color: "var(--igs-violet)" }}>
                  <IconUsers size={16} />
                </span>
                Connected Designer Sessions
                <span className={`igs-pill ${designers.length > 0 ? "igs-pill-violet" : ""}`} style={{ height: 19 }}>
                  {designers.length}
                </span>
              </h3>
            </div>
            {designers.length === 0 ? (
              <div className="igs-card-body" style={{ color: "var(--igs-text-dim)" }}>
                No Designers connected — live resource mutations are safe to apply.
              </div>
            ) : (
              <>
                <table className="igs-list-table">
                  <thead>
                    <tr>
                      <th>User</th>
                      <th>Project</th>
                      <th>Address</th>
                    </tr>
                  </thead>
                  <tbody>
                    {designers.map((d) => (
                      <tr key={d.sessionId}>
                        <td>
                          <strong>{d.username}</strong>
                        </td>
                        <td className="igs-mono" style={{ fontSize: 12 }}>
                          {d.projectName || "—"}
                        </td>
                        <td className="igs-mono" style={{ fontSize: 11.5, color: "var(--igs-text-dim)" }}>
                          {d.remoteAddress}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                <div className="igs-banner igs-banner-warning" style={{ borderTop: "1px solid var(--igs-border)", borderBottom: "none" }}>
                  <span style={{ display: "flex", gap: 8 }}>
                    <IconAlert size={13} />
                    Checkout, pull, merge, discard and imports will ask for confirmation to avoid overwriting unsaved
                    Designer edits.
                  </span>
                </div>
              </>
            )}
          </div>

          {/* Environment */}
          <div className="igs-card">
            <div className="igs-card-header">
              <h3 className="igs-card-title">
                <IconShield size={16} /> Ignition 8.3 Environment &amp; Safety
              </h3>
              <span style={{ display: "inline-flex", gap: 6 }}>
                <button
                  type="button"
                  className="igs-btn igs-btn-sm"
                  disabled={busy}
                  title="Remove administrative data for worktrees whose folders are gone"
                  onClick={() =>
                    onAction("Prune worktrees", () => gitApi.pruneWorktrees(repoId), { successTitle: "Stale worktrees pruned" })
                  }
                >
                  <IconTrash size={12} /> Prune Worktrees
                </button>
                <button type="button" className="igs-btn igs-btn-teal igs-btn-sm" disabled={busy} onClick={onRescan}>
                  <IconSpark size={12} /> Rescan
                </button>
              </span>
            </div>
            <div className="igs-card-body">
              <div className="igs-kv-grid">
                <span className="igs-kv-label">Gateway</span>
                <span className="igs-kv-val">
                  {overview?.gatewayName || "—"} <span style={{ color: "var(--igs-text-dim)" }}>v{overview?.ignitionVersion || "?"}</span>
                </span>

                <span className="igs-kv-label">Git engine</span>
                <span className="igs-kv-val">
                  <span className="igs-pill" style={{ height: 20 }}>
                    <IconTerminal size={11} />
                    {engine ? (engine.engineType === "NATIVE_CLI" ? "Native Git CLI" : "JGit (embedded)") : "—"}{" "}
                    {engine?.gitVersion}
                  </span>
                  {engine && !engine.worktreesSupported && (
                    <span className="igs-pill igs-pill-warning" style={{ height: 20, marginLeft: 6 }}>
                      worktrees limited
                    </span>
                  )}
                  {engine?.notes && (
                    <div style={{ fontSize: 11, color: "var(--igs-text-dim)", marginTop: 4 }}>{engine.notes}</div>
                  )}
                </span>

                <span className="igs-kv-label">Deployment mode</span>
                <span className="igs-kv-val igs-mono">{overview?.activeDeploymentMode || "—"}</span>

                <span className="igs-kv-label">Protected mode</span>
                <span className="igs-kv-val">
                  {overview?.protectedMode ? (
                    <span className="igs-pill igs-pill-danger" style={{ height: 20 }}>
                      <IconShield size={11} /> ON — destructive ops restricted
                    </span>
                  ) : (
                    <span className="igs-pill igs-pill-success" style={{ height: 20 }}>
                      off
                    </span>
                  )}
                </span>

                <span className="igs-kv-label">.gitignore</span>
                <span className="igs-kv-val">
                  {hasGitignore ? (
                    <span className="igs-pill igs-pill-success" style={{ height: 20 }}>
                      <IconCheck size={11} /> Ignition-safe rules present
                    </span>
                  ) : (
                    <span className="igs-pill igs-pill-warning" style={{ height: 20 }}>
                      <IconAlert size={11} /> missing
                    </span>
                  )}
                </span>

                <span className="igs-kv-label">Sensitive files tracked</span>
                <span className="igs-kv-val">
                  {sensitiveTracked ? (
                    <span className="igs-pill igs-pill-danger" style={{ height: 20 }}>
                      <IconAlert size={11} /> review tracked secrets
                    </span>
                  ) : (
                    <span className="igs-pill igs-pill-success" style={{ height: 20 }}>
                      none detected
                    </span>
                  )}
                </span>

                <span className="igs-kv-label">Repository path</span>
                <span className="igs-kv-val igs-mono" style={{ fontSize: 11.5 }}>
                  {activeRepo?.path || "—"}
                </span>

                <span className="igs-kv-label">Worktrees base</span>
                <span className="igs-kv-val igs-mono" style={{ fontSize: 11.5 }}>
                  {overview?.worktreesBaseDir || "—"}
                </span>
              </div>
            </div>
          </div>
        </div>
    </div>
  );
};
