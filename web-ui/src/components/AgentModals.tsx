import React, { useEffect, useMemo, useState } from "react";
import { gitApi } from "../api/gitApi";
import { AgentManifestResponse, BranchInfo } from "../types/git";
import { copyToClipboard } from "../utils/format";
import { IconBot, IconCheck, IconCopy, IconPlug, IconRefresh } from "./Icons";
import { Modal } from "./Modal";
import { Select } from "./Select";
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
      title="Claim agent worktree"
      icon={<IconBot size={16} />}
      onClose={onClose}
      maxWidth={520}
      footer={
        <>
          <button type="button" className="igs-btn" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="button" className="igs-btn igs-btn-primary" onClick={submit} disabled={busy || (touched && !!error)}>
            {busy ? "Claiming…" : "Claim worktree"}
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
            <Select
              id="igs-claim-base"
              value={base}
              onChange={setBase}
              options={[
                ...local.map((b) => ({
                  value: b.name,
                  label: `${b.name}${b.current ? " (live)" : ""}`,
                })),
                ...(base && !local.some((b) => b.name === base) ? [{ value: base, label: base }] : []),
              ]}
            />
          </div>
          <div className="igs-field">
            <label htmlFor="igs-claim-branch">Branch name (optional)</label>
            <input
              id="igs-claim-branch"
              className="igs-input"
              placeholder={suggested}
              value={branch}
              onChange={(e) => setBranch(e.target.value)}
            />
          </div>
        </div>
        <span className="igs-field-hint">
          Creates <span>{branchName}</span> in an isolated linked worktree outside the Gateway scan path.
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

  const origin = typeof window !== "undefined" && window.location.origin !== "null" ? window.location.origin : "http://localhost:8088";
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
      title="Connect an AI agent"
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
        Git Studio v0.5.1 lets agents list, read, write, validate, preview, and commit files in isolated remote worktrees.
        No Docker bind mount is required.
      </div>
      <details className="igs-connect-details">
        <summary>18 MCP tools</summary>
        <ul>
          <li><code>ignition_git_manifest</code></li>
          <li><code>ignition_git_repos</code></li>
          <li><code>ignition_git_claim_worktree</code></li>
          <li><code>ignition_git_list_worktrees</code></li>
          <li><code>ignition_git_list_worktree_files</code></li>
          <li><code>ignition_git_read_worktree_file</code></li>
          <li><code>ignition_git_write_worktree_file</code></li>
          <li><code>ignition_git_delete_worktree_file</code></li>
          <li><code>ignition_git_validate_worktree</code></li>
          <li><code>ignition_git_merge_preview</code></li>
          <li><code>ignition_git_renew_lease</code></li>
          <li><code>ignition_git_commit_worktree</code></li>
          <li><code>ignition_git_set_worktree_status</code></li>
          <li><code>ignition_git_diff_worktree</code></li>
          <li><code>ignition_git_semantic_diff</code></li>
          <li><code>ignition_git_conflicts</code></li>
          <li><code>ignition_git_list_visual_previews</code></li>
          <li><code>ignition_git_upload_visual_preview</code></li>
        </ul>
      </details>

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
        <label>MCP server configuration</label>
        <CodeBlock label="mcp.json" code={mcpConfig} />
        <span className="igs-field-hint">
          Use an Ignition API token with Git Studio access; it is sent as <span>{authHeader}</span>.
        </span>
      </div>

      <div className="igs-field">
        <label>Quick start with curl</label>
        <CodeBlock label="shell" code={curl} />
      </div>

      {manifest && manifest.endpoints.length > 0 && (
        <details className="igs-connect-details">
          <summary>{manifest.endpoints.length} agent endpoints</summary>
          <ul>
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
