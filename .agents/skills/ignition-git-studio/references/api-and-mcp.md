# Ignition Git Studio v0.5.0 — MCP, REST API & Security Reference

Detailed reference for the [`ignition-git-studio`](../SKILL.md) skill.

---

## 1. MCP Server Setup

Requires Node.js 22+ (zero `npm install`).

```json
{
  "mcpServers": {
    "ignition-git-studio": {
      "command": "node",
      "args": ["/srv/factory/repos/ignition-git-studio/tools/git-studio-mcp.mjs"],
      "env": {
        "IGNITION_URL": "http://127.0.0.1:8088",
        "IGNITION_API_TOKEN": "<your-ignition-8.3-api-token>",
        "IGNITION_DEFAULT_REPO": "project:PlantSCADA"
      }
    }
  }
}
```

### The 18 MCP Tools (`git-studio-mcp.mjs` v0.5.0)

`promote_worktree`, `allowInvalidJson`, `forceSensitive`, and `force` are intentionally **removed**
from MCP agent tools. `repoId` is required on every repo-scoped call (either passed explicitly or
provided via `IGNITION_DEFAULT_REPO`).

| Tool | Method & Route | Parameters (`*` required) |
|---|---|---|
| `ignition_git_manifest` | `GET /agent/manifest` | *(none)* |
| `ignition_git_repos` | `GET /overview` | *(none; filtered for `AGENT`)* |
| `ignition_git_claim_worktree` | `POST /agent/worktree/claim` | `agentName*`, `task*`, `repoId`, `name`, `branch`, `baseRef`, `reservedResources` |
| `ignition_git_list_worktrees` | `GET /agent/worktrees` | `repoId` |
| `ignition_git_list_worktree_files` | `GET /agent/worktree/files` | `worktreePath*`, `repoId`, `prefix`, `offset`, `limit` (1–500) |
| `ignition_git_read_worktree_file` | `GET /agent/worktree/file` | `worktreePath*`, `path*`, `repoId` |
| `ignition_git_write_worktree_file` | `POST /agent/worktree/file` | `worktreePath*`, `path*`, `content*`, `repoId`, `expectedHeadSha` |
| `ignition_git_delete_worktree_file` | `POST /agent/worktree/delete-file` | `worktreePath*`, `path*`, `repoId`, `expectedHeadSha` |
| `ignition_git_validate_worktree` | `GET /agent/worktree/validate` | `worktreePath*`, `repoId` |
| `ignition_git_merge_preview` | `GET /agent/worktree/merge-preview` | `worktreePath*`, `repoId` |
| `ignition_git_renew_lease` | `POST /agent/worktree/renew-lease` | `worktreePath*`, `repoId` |
| `ignition_git_commit_worktree` | `POST /agent/worktree/commit` | `worktreePath*`, `message*`, `repoId`, `authorName`, `authorEmail`, `markReady`, `expectedHeadSha` |
| `ignition_git_set_worktree_status` | `POST /agent/worktree/status` | `worktreePath*`, `status*` (`WORKING\|READY\|ABANDONED`), `repoId`, `note` |
| `ignition_git_diff_worktree` | `GET /diff` | `worktreePath*`, `path*`, `repoId` |
| `ignition_git_semantic_diff` | `GET /diff/semantic` | `worktreePath*`, `path*`, `repoId`, `staged`, `commitSha` |
| `ignition_git_conflicts` | `GET /conflicts` | `repoId` (`REVIEWER`/`RELEASER`/`ADMIN` required) |
| `ignition_git_list_visual_previews` | `GET /agent/worktree/previews` | `worktreePath*`, `repoId`, `resourcePath` |
| `ignition_git_upload_visual_preview` | `POST /agent/worktree/preview` | `worktreePath*`, `resourcePath*`, `viewport*`, `repoId`, `expectedHeadSha`, `baseSha`, `renderer`, `note`, `beforePngBase64`, `afterPngBase64`, `diffPngBase64`, `beforeMetrics`, `afterMetrics`, `consoleErrorSamples` |

---

## 2. REST API & RBAC Matrix

Base URL: `${IGNITION_URL}/data/git-studio/api`
Minimum safe Gateway runtime: **Ignition 8.3.11+** (`CVE-2026-114938` / Java4Shell).

### Principal Roles

| Role | Granted By | Capabilities |
|---|---|---|
| `AGENT` | Default for all API tokens (`X-Ignition-API-Token` / bearer `Authorization`) | Scoped to allowed project repos (`gateway-data` blocked by default), owned worktrees only, allowed Ignition resource paths, `WORKING`/`READY`/`ABANDONED` status, off-live validation & merge preview |
| `REVIEWER` | Verified human session matching `reviewerRoles` / `reviewerActors` | Read-only repo inspection + `agent.approve` (SHA-bound approval) |
| `RELEASER` | Verified human session matching `releaserRoles` / `releaserActors` / legacy `promoteActors` | Live mutations, `agent.promote` (exact approved `approvedSha`), branch/merge/stash/remote ops, `rescan` |
| `ADMIN` | Verified human session matching `adminRoles` / `adminActors` (or default when no allowlist property is set) | Implies `RELEASER` + `REVIEWER`, plus `repo.init`, low-level `worktree.*`, `remote.add`/`remove`, `ssh.*`, `ssh.knownHosts.*` |

### Key v0.4.1 / v0.5.0 Routes

| Method & Path | Role | Notes |
|---|---|---|
| `GET /agent/worktree/validate` | `AGENT`+ | Validates changed Ignition JSON/resource files & scans for secrets |
| `GET /agent/worktree/merge-preview` | `AGENT`+ | Pure in-core JGit 3-way merge preview + sibling overlaps (zero live writes) |
| `POST /agent/worktree/renew-lease` | `AGENT`+ | Extends `leaseExpiresEpochSeconds` for owned worktree |
| `GET /agent/worktree/previews` | `AGENT`+ | Lists stored visual preview captures for an owned worktree (optional `resourcePath`) |
| `POST /agent/worktree/preview` | `AGENT`+ | Uploads before/after/diff PNGs + render metrics (max 4 MiB body, 1.5 MiB/PNG) |
| `POST /agent/worktree/preview/delete` | `AGENT`+ | Deletes one capture (`id`) or all captures for a worktree |
| `GET /agent/worktree/preview-image` | `AGENT`+ | Fetches binary `image/png` (`kind=before\|after\|diff`) for a capture `id` |
| `POST /agent/worktree/approve` | `REVIEWER`/`ADMIN` | SHA-binds approval after validation, secret scan, and clean merge preview |
| `GET /ssh/known-hosts` | `ADMIN` | Lists trusted SSH host keys and SHA-256 fingerprints |
| `POST /ssh/known-hosts/add` | `ADMIN` | Validates & atomically pins an SSH host key (`StrictHostKeyChecking=yes`) |
| `POST /ssh/known-hosts/remove` | `ADMIN` | Removes a pinned SSH host entry |

### Request Body Size Limits

- `4 MiB` for `agent/worktree/preview` (`1.5 MiB` max per decoded PNG)
- `768 KiB` for `agent.writeFile`, `conflicts.resolve`, `ssh.import`
- `64 KiB` for all other `POST` endpoints (`HTTP 413 PAYLOAD_TOO_LARGE` if exceeded)

### Visual Preview Runner (`tools/git-studio-preview.mjs`)

Pure Node.js 22+ script using headless Chromium over CDP and `tools/png-diff.mjs` (zero npm deps):

```bash
node tools/git-studio-preview.mjs \
  --url http://127.0.0.1:8088 \
  --repo project:PlantSCADA \
  --worktree /path/to/worktree \
  --viewports desktop,mobile \
  --sandbox-container ignition-sandbox
```

- Supports `--sandbox-projects-dir`, `--sandbox-container` (default container user, never `-u 0`),
  or disposable `--docker-image <tag>` (removed in `finally`).
- Computes pixel diffs with `diffPngBuffers` (dim grayscale unchanged, `#F43F5E` magenta changed,
  `#38BDF8` cyan size mismatch).
- Collects `consoleErrors` (+ up to 10 redacted samples), `qualityWarnings`, `horizontalOverflowPx`,
  `pixelDiffPercent`, and `renderTimeMs`.

### Security System Properties

- `-Dgitstudio.adminRoles`, `-Dgitstudio.releaserRoles`, `-Dgitstudio.reviewerRoles`
- `-Dgitstudio.adminActors`, `-Dgitstudio.releaserActors`, `-Dgitstudio.reviewerActors`, `-Dgitstudio.agentActors`
- `-Dgitstudio.promoteActors` (legacy; grants `RELEASER` for verified human sessions)
- `-Dgitstudio.allowApiTokenPrivileged=false` (default `false`)
- `-Dgitstudio.blockApiTokenPromote=true` (default `true`)
- `-Dgitstudio.requireIndependentReviewer=false` (when `true`, blocks self-approval even for human sessions)
- `-Dgitstudio.allowAgentGatewayData=false` (default `false`)
- `-Dgitstudio.agentAllowedRepos=<csv>` (optional allowlist of project repo IDs for agents)
- `-Dgitstudio.maxWorktreesPerRepo=16`
- `-Dgitstudio.worktreeLeaseSeconds=14400`
- `-Dgitstudio.allowLegacyPromoteModes=false` (gates `import`, `switch`, and `worktree.importResource`)
- `-Dgitstudio.allowLocalFileRemotes=false`
- `-Dgitstudio.allowInsecureHttp=false`
- `-Dgitstudio.allowPrivateRemotes=false`
- `-Dgitstudio.allowedRemoteHosts=<csv>`

---

## 3. Action Response Codes & HTTP Statuses

| `code` | HTTP | Meaning |
|---|---|---|
| `OK` | `200` | Operation succeeded |
| `RBAC_DENIED` | `403` | Caller not authorized by deny-by-default RBAC matrix |
| `WORKTREE_OWNERSHIP_DENIED` | `403` | Agent tried to access another principal's worktree |
| `SELF_APPROVAL_DENIED` | `403` | Reviewer cannot approve their own worktree commit |
| `STALE_REVISION` | `409` | `expectedHeadSha` / `expectedSha` no longer matches current SHA |
| `LEASE_EXPIRED` | `409` | Worktree lease expired; call `renew-lease` before writing/committing |
| `MERGE_CONFLICT` | `409` | 3-way merge detected conflicts (`blockedPaths`) |
| `RESOURCE_RESERVED` | `409` | Requested `reservedResources` overlaps an active sibling worktree |
| `PAYLOAD_TOO_LARGE` | `413` | POST body exceeded endpoint byte cap |
| `PROMOTE_ROLLED_BACK` | `500` | Post-merge step/rescan failed; live repo rolled back to `preLiveSha` |
| `PATH_NOT_ALLOWED` | `400` | Agent attempted to modify a non-Ignition resource path |
| `SECRET_DETECTED` | `400` | Secret scanner matched potential credential (redacted rule + line only) |
| `INVALID_JSON` | `400` | Strict JSON syntax error |
| `VALIDATION_FAILED` | `400` | Ignition structural validation error |
| `NOT_APPROVED` | `400` | Promotion requires clean `READY` worktree with matching `approvedSha` |
| `NOT_READY` | `400` | Approval requires `READY` status |
| `WORKTREE_DIRTY` | `400` | Approval/promotion requires clean worktree |
| `LIVE_DIRTY` | `400` | Promotion requires clean live working tree |
| `PROMOTE_MODE_DISABLED` | `400` | `import`/`switch`/`worktree.importResource` disabled by policy |
| `WARNING_SENSITIVE` | `400` | Sensitive or reserved file path blocked |
| `WARNING_DESIGNERS_CONNECTED` | `400` | Active Designer sessions connected |
| `PROTECTED_MODE` | `400` | Gateway running in protected mode |
| `ERROR` | `500` | Unexpected Git or I/O error |

---

## 4. SSH Host Key Pinning (`known_hosts`)

SSH strictly enforces `StrictHostKeyChecking=yes` in both the JGit SSHD and native Git CLI engines.
Unknown hosts are rejected until an `ADMIN` pins their key via:

```bash
POST /data/git-studio/api/ssh/known-hosts/add
{ "host": "github.com", "keyType": "ssh-ed25519", "keyBase64": "<base64-host-key>" }
```

Manage entries with `GET /ssh/known-hosts` and `POST /ssh/known-hosts/remove`.
`file://`, `http://`, `git://`, `ext::`, and loopback/link-local/RFC1918/ULA hosts are blocked by default.
