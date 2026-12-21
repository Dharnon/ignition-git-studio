import React, { useState } from "react";
import { RepoSummary } from "../types/git";
import { IconCheck, IconGitBranch, IconShield } from "./Icons";

interface EmptyRepoOnboardingProps {
  repo: RepoSummary;
  busy: boolean;
  onInitRepo: (defaultBranch: string) => void;
}

export const EmptyRepoOnboarding: React.FC<EmptyRepoOnboardingProps> = ({
  repo,
  busy,
  onInitRepo,
}) => {
  const [defaultBranch, setDefaultBranch] = useState("main");

  return (
    <div className="igs-empty-center">
      <div className="igs-onboarding-card">
        <div className="igs-onboarding-icon">
          <IconGitBranch size={22} />
        </div>
        <h2 className="igs-onboarding-title">Initialize Git for {repo.label}</h2>
        <p className="igs-onboarding-desc">
          This {repo.kind === "GATEWAY_DATA" ? "Ignition 8.3 Gateway data directory" : "Ignition project"} is
          not yet tracked by Git. Initializing creates a repository at{" "}
          <span className="igs-mono" style={{ color: "var(--igs-text)" }}>
            {repo.path}
          </span>{" "}
          with an Ignition 8.3–safe <span className="igs-mono">.gitignore</span> so secrets, internal
          databases, logs, and linked worktrees are never accidentally committed.
        </p>

        <div className="igs-onboarding-rules">
          <div className="igs-rule-box">
            <h4 style={{ color: "var(--igs-success)" }}>
              <IconCheck size={12} /> Safe to Track
            </h4>
            <ul>
              <li>
                <span className="igs-mono">projects/</span> (Perspective, Scripts, Queries)
              </li>
              <li>
                <span className="igs-mono">config/resources/core/</span> (8.3 JSON config)
              </li>
              <li>
                <span className="igs-mono">config/resources/dev|prod/</span> (mode overlays)
              </li>
            </ul>
          </div>
          <div className="igs-rule-box">
            <h4 style={{ color: "var(--igs-amber)" }}>
              <IconShield size={12} /> Automatically Excluded
            </h4>
            <ul>
              <li>
                <span className="igs-mono">config/local/</span> &amp; secret keys / certs
              </li>
              <li>
                <span className="igs-mono">db/</span>, <span className="igs-mono">logs/</span>,{" "}
                <span className="igs-mono">temp/</span>, <span className="igs-mono">jar-cache/</span>
              </li>
              <li>
                <span className="igs-mono">git-worktrees/</span> linked checkout directory
              </li>
            </ul>
          </div>
        </div>

        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            gap: 12,
            flexWrap: "wrap",
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <label
              htmlFor="igs-init-branch"
              style={{ fontSize: 12, color: "var(--igs-text-muted)", fontWeight: 600 }}
            >
              Default Branch
            </label>
            <input
              id="igs-init-branch"
              className="igs-input igs-mono"
              style={{ width: 130 }}
              value={defaultBranch}
              onChange={(e) => setDefaultBranch(e.target.value)}
              placeholder="main"
            />
          </div>
          <button
            type="button"
            className="igs-btn igs-btn-primary"
            style={{ height: 34, padding: "0 16px", fontSize: 13 }}
            disabled={busy || !defaultBranch.trim()}
            onClick={() => onInitRepo(defaultBranch.trim())}
          >
            <IconGitBranch size={14} />
            {busy ? "Initializing Repository..." : "Initialize Git Repository"}
          </button>
        </div>
      </div>
    </div>
  );
};
