import React from "react";
import { OverviewResponse, RepoSummary, StatusResponse, ThemeMode } from "../types/git";
import { IconArrowDown, IconArrowUp, IconCloudSync, IconGitBranch, IconMoon, IconRefresh, IconSidebar, IconSync, IconSun } from "./Icons";
import { Select } from "./Select";

interface TopBarProps {
  overview: OverviewResponse | null;
  activeRepo: RepoSummary | null;
  status: StatusResponse | null;
  theme: ThemeMode;
  busyAction: string | null;
  sidebarCollapsed: boolean;
  onToggleSidebar: () => void;
  onSelectRepo: (repoId: string) => void;
  onToggleTheme: () => void;
  onOpenSync: () => void;
  onRescan: () => void;
  onRefresh: () => void;
}

/** Single-row workbench title bar: brand · repo · branch on the left, four actions on the right. */
export const TopBar: React.FC<TopBarProps> = ({
  overview,
  activeRepo,
  status,
  theme,
  busyAction,
  sidebarCollapsed,
  onToggleSidebar,
  onSelectRepo,
  onToggleTheme,
  onOpenSync,
  onRescan,
  onRefresh,
}) => {
  const repos = overview?.repos || [];
  const initialized = activeRepo?.initialized ?? false;
  const branchName = status?.branch || activeRepo?.branch || "—";
  const detached = status?.detachedHead ?? activeRepo?.detachedHead ?? false;
  const ahead = status?.ahead ?? activeRepo?.ahead ?? 0;
  const behind = status?.behind ?? activeRepo?.behind ?? 0;
  const dirtyCount =
    status != null
      ? status.files.length + (status.hiddenMetadataCount || 0)
      : (activeRepo?.stagedCount ?? 0) + (activeRepo?.unstagedCount ?? 0) + (activeRepo?.untrackedCount ?? 0);
  const busy = busyAction !== null;
  const subtitle = overview ? `${overview.gatewayName} · Ignition ${overview.ignitionVersion}` : "Ignition 8.3";

  return (
    <header className="igs-topbar">
      <div className="igs-topbar-left">
        {initialized && (
          <button
            type="button"
            className={`igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm ${sidebarCollapsed ? "" : "is-on"}`}
            onClick={onToggleSidebar}
            title={sidebarCollapsed ? "Show sidebar (Alt+E)" : "Hide sidebar (Alt+E)"}
            aria-label="Toggle sidebar"
            aria-pressed={!sidebarCollapsed}
          >
            <IconSidebar collapsed={sidebarCollapsed} />
          </button>
        )}
        <div className="igs-brand" title={`Ignition Git Studio — ${subtitle}`}>
          <div className="igs-brand-mark">
            <IconGitBranch size={16} />
          </div>
          <span className="igs-brand-title">Git Studio</span>
        </div>

        <Select
          size="sm"
          className="igs-repo-select"
          aria-label="Select repository"
          value={activeRepo?.id || ""}
          onChange={onSelectRepo}
          disabled={repos.length === 0}
          placeholder="Loading repositories…"
          title={activeRepo?.path}
          options={repos.map((r) => ({
            value: r.id,
            label: `${r.label}${!r.initialized ? " (uninitialized)" : ""}`,
            title: r.path,
          }))}
        />

        {initialized && (
          <span
            className={`igs-branch-pill ${detached ? "is-detached" : ""}`}
            title={`${detached ? "Detached HEAD" : `On branch ${branchName}`}${
              dirtyCount > 0 ? ` · ${dirtyCount} uncommitted change${dirtyCount === 1 ? "" : "s"}` : " · clean"
            }`}
          >
            <IconGitBranch size={16} />
            <span className="igs-truncate">{detached ? `detached ${branchName}` : branchName}</span>
            {ahead > 0 && <span className="igs-branch-sync"><IconArrowUp size={12} />{ahead}</span>}
            {behind > 0 && <span className="igs-branch-sync"><IconArrowDown size={12} />{behind}</span>}
            {dirtyCount > 0 && <span className="igs-dirty-dot" aria-label="Uncommitted changes" />}
          </span>
        )}
      </div>

      <div className="igs-topbar-right">
        <button
          type="button"
          className="igs-btn igs-btn-sm"
          disabled={!initialized}
          onClick={onOpenSync}
          title="Remotes, fetch / pull / push, stashes, Designers & safety (Alt+S)"
        >
          <IconCloudSync size={16} />
          <span>Sync</span>
        </button>
        <button
          type="button"
          className="igs-btn igs-btn-sm"
          disabled={!activeRepo || busy}
          onClick={onRescan}
          title="Trigger an Ignition 8.3 live filesystem rescan"
        >
          <IconSync size={16} />
          <span>Rescan</span>
        </button>
        <button
          type="button"
          className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
          onClick={onRefresh}
          disabled={busy}
          title="Refresh (Alt+R)"
          aria-label="Refresh repository state"
        >
          <IconRefresh size={16} className={busyAction === "refresh" ? "igs-spin" : undefined} />
        </button>
        <button
          type="button"
          className="igs-btn igs-btn-ghost igs-btn-icon igs-btn-sm"
          onClick={onToggleTheme}
          title={theme === "dark" ? "Light theme (Alt+T)" : "Dark theme (Alt+T)"}
          aria-label="Toggle theme"
        >
          {theme === "dark" ? <IconSun size={16} /> : <IconMoon size={16} />}
        </button>
      </div>
    </header>
  );
};
