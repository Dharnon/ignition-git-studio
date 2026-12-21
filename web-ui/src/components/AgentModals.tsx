import React, { useEffect, useMemo, useState } from "react";
import { gitApi } from "../api/gitApi";
import { AgentManifestResponse, BranchInfo } from "../types/git";
import { copyToClipboard } from "../utils/format";
import { IconBot, IconCheck, IconCopy, IconPlug, IconRefresh } from "./Icons";
import { Modal } from "./Modal";
import { AGENT_NAMES, AgentBadge, errMsg } from "./shared";

function slugify(text: string): string {
  return text
    .toLowerCase()
    .normalize("NFKD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .split("-")
    .slice(0, 5)
    .join("-")
    .slice(0, 40);
}

/* ==================== Claim worktree ==================== */

export interface ClaimParams {
  agentName: string;
  task: string;
  baseRef?: string;
  branch?: string;
}

export const ClaimWorktreeModal: React.FC<{
  branches: BranchInfo[];
  currentBranch: string;
  baseRef?: string;
  busy: boolean;
  onClose: () => void;
  onSubmit: (p: ClaimParams) => Promise<boolean>;
}> = ({ branches, currentBranch, baseRef, busy, onClose, onSubmit }) => {
  const local = branches.filter((b) => !b.remote);
  const [agent, setAgent] = useState<string>("claude");
  const [task, setTask] = useState("");
  const [base, setBase] = useState(baseRef || currentBranch || local[0]?.name || "");
  const [branch, setBranch] = useState("");
  const [touched, setTouched] = useState(false);

  const suggested = `agent/${agent}/${slugify(task) || "task"}`;
  const branchName = branch.trim() || suggested;
  const taken = local.some((b) => b.name === branchName);
  const error = !task.trim()
    ? "Describe the task so other agents and reviewers know what this worktree is for"
    : /\s/.test(branch.trim())
    ? "Branch names cannot contain spaces"
    : taken
    ? `Branch ${branchName} already exists`
    : null;

  const submit = async () => {
    setTouched(true);
    if (error || busy) return;
    const ok = await onSubmit({
      agentName: agent,
      task: task.trim(),
      baseRef: base || undefined,
      branch: branch.trim() || undefined,
    });
    if (ok) onClose();
  };

  return (
    <Modal
      title="Claim Agent Worktree"
      icon={<IconBot size={16} />}
      onClose={onClose}
      maxWidth={520}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Claiming…" : "Claim Worktree"}
          </button>
        </>
      }
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
        style={{ display: "flex", flexDirection: "column", gap: 12 }}
      >
        <div className="igs-field">
          <label>Agent</label>
          <div className="igs-agent-picker" role="radiogroup" aria-label="Agent">
            {AGENT_NAMES.map((a) => (
              <button
                key={a}
                type="button"
                role="radio"
                aria-checked={agent === a}
                className={`igs-agent-pick ${agent === a ? "is-active" : ""}`}
                onClick={() => setAgent(a)}
              >
                <AgentBadge name={a} />
              </button>
            ))}
          </div>
        </div>
        <div className="igs-field">
          <label htmlFor="igs-claim-task">Task</label>
          <input
            id="igs-claim-task"
            className="igs-input"
            autoFocus
            placeholder="Alarm Banner KPI redesign"
            value={task}
            maxLength={120}
            onChange={(e) => setTask(e.target.value)}
          />
        </div>
        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
          <div className="igs-field">
            <label htmlFor="igs-claim-base">Base branch</label>
            <select id="igs-claim-base" className="igs-select igs-mono" value={base} onChange={(e) => setBase(e.target.value)}>
              {local.map((b) => (
                <option key={b.fullName} value={b.name}>
                  {b.name}
                  {b.current ? " (live)" : ""}
                </option>
              ))}
              {base && !local.some((b) => b.name === base) && <option value={base}>{base}</option>}
            </select>
          </div>
          <div className="igs-field">
            <label htmlFor="igs-claim-branch">Branch name (optional)</label>
            <input
              id="igs-claim-branch"
              className="igs-input igs-mono"
              placeholder={suggested}
              value={branch}
              onChange={(e) => setBranch(e.target.value)}
            />
          </div>
        </div>
        <span className="igs-field-hint">
          Creates <span className="igs-mono">{branchName}</span> in an isolated linked worktree outside the Gateway scan path.
          Nothing reaches the live Gateway until you merge or import it.
        </span>
        {touched && error && (
          <span className="igs-field-hint" style={{ color: "var(--igs-danger)" }}>
            {error}
          </span>
        )}
        <button type="submit" style={{ display: "none" }} aria-hidden="true" />
      </form>
    </Modal>
  );
};

/* ==================== Connect agent (MCP) ==================== */

const CodeBlock: React.FC<{ code: string; label: string }> = ({ code, label }) => {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const t = window.setTimeout(() => setCopied(false), 1500);
    return () => window.clearTimeout(t);
  }, [copied]);
  return (
    <div className="igs-code">
      <div className="igs-code-head">
        <span>{label}</span>
        <button
          type="button"
          className="igs-btn igs-btn-ghost igs-btn-xs"
          onClick={() => copyToClipboard(code).then(setCopied)}
          aria-label={`Copy ${label}`}
        >
          {copied ? <IconCheck size={11} /> : <IconCopy size={11} />} {copied ? "Copied" : "Copy"}
        </button>
      </div>
      <pre className="igs-mono">{code}</pre>
    </div>
  );
};

export const ConnectAgentModal: React.FC<{ repoId: string; onClose: () => void }> = ({ repoId, onClose }) => {
  const [manifest, setManifest] = useState<AgentManifestResponse | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    gitApi
      .getAgentManifest()
      .then((m) => !cancelled && setManifest(m))
      .catch((e) => !cancelled && setError(errMsg(e)));
    return () => {
      cancelled = true;
    };
  }, []);

  const origin = typeof window !== "undefined" ? window.location.origin : "http://localhost:8088";
  const authHeader = manifest?.authHeader || "X-Ignition-API-Token";
  const apiBase = manifest?.apiBasePath || "/data/git-studio/api";

  const mcpConfig = useMemo(
    () =>
      JSON.stringify(
        {
          mcpServers: {
            "ignition-git-studio": {
              command: "node",
              args: ["/path/to/ignition-git-studio/tools/git-studio-mcp.mjs"],
              env: {
                IGNITION_URL: origin,
                IGNITION_API_TOKEN: "<your-ignition-api-token>",
              },
            },
          },
        },
        null,
        2
      ),
    [origin]
  );

  const curl = [
    `export IGNITION_URL="${origin}"`,
    `export IGNITION_API_TOKEN="<your-ignition-api-token>"`,
    ``,
    `# Discover the agent API`,
    `curl -s -H "${authHeader}: $IGNITION_API_TOKEN" "$IGNITION_URL${apiBase}/agent/manifest"`,
    ``,
    `# Claim an isolated worktree for a task`,
    `curl -s -X POST -H "${authHeader}: $IGNITION_API_TOKEN" -H "Content-Type: application/json" \\`,
    `  -d '{"repoId":"${repoId || manifest?.repoIds?.[0] || "gateway"}","agentName":"claude","task":"Alarm Banner KPI redesign"}' \\`,
    `  "$IGNITION_URL${apiBase}/agent/worktree/claim"`,
  ].join("\n");

  return (
    <Modal
      title="Connect an AI Agent"
      icon={<IconPlug size={16} />}
      onClose={onClose}
      maxWidth={680}
      footer={
        <button type="button" className="igs-btn igs-btn-primary" onClick={onClose}>
          Done
        </button>
      }
    >
      <div className="igs-connect-intro">
        Agents (Claude Code, Codex, Gemini CLI…) talk to this Gateway through the bundled MCP server{" "}
        <span className="igs-mono">tools/git-studio-mcp.mjs</span>. Every agent claims its own worktree, so it never edits
        live resources — you review and merge from this sidebar.
        {manifest && (
          <span className="igs-connect-meta">
            Module v{manifest.moduleVersion} · auth header <span className="igs-mono">{manifest.authHeader}</span> · repos{" "}
            <span className="igs-mono">{manifest.repoIds.join(", ") || "—"}</span>
          </span>
        )}
      </div>

      {error && (
        <div className="igs-field-hint" style={{ color: "var(--igs-amber)" }}>
          Could not load the agent manifest ({error}). The defaults below still apply.
        </div>
      )}
      {!manifest && !error && (
        <div className="igs-field-hint">
          <IconRefresh size={11} className="igs-spin" /> Loading agent manifest…
        </div>
      )}

      <div className="igs-field">
        <label>1 · MCP server config (Claude Code / Codex / Gemini)</label>
        <CodeBlock label="mcp.json" code={mcpConfig} />
        <span className="igs-field-hint">
          Use an Ignition API token with Git Studio access; it is sent as <span className="igs-mono">{authHeader}</span>.
        </span>
      </div>

      <div className="igs-field">
        <label>2 · Quick start with curl</label>
        <CodeBlock label="shell" code={curl} />
      </div>

      {manifest && manifest.endpoints.length > 0 && (
        <details className="igs-connect-details">
          <summary>{manifest.endpoints.length} agent endpoints</summary>
          <ul className="igs-mono">
            {manifest.endpoints.map((e) => (
              <li key={e}>{e}</li>
            ))}
          </ul>
        </details>
      )}
      {manifest?.quickStartGuide && (
        <details className="igs-connect-details">
          <summary>Agent workflow guide</summary>
          <pre className="igs-connect-guide">{manifest.quickStartGuide}</pre>
        </details>
      )}
    </Modal>
  );
};
