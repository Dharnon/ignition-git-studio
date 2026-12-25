# Reference

[Back to the README](../README.md)

## Visual Perspective Preview Runner

`tools/git-studio-preview.mjs` and `tools/png-diff.mjs` are zero-dependency Node.js 22+ scripts that render real Before/After Perspective views into synthetic projects (`igs-preview-before` and `igs-preview-after`, zero PLC/OPC/DB connections) via headless Chromium CDP and upload PNGs + QA metrics back to Git Studio:

```bash
node tools/git-studio-preview.mjs \
  --url http://127.0.0.1:8088 \
  --token "$IGNITION_API_TOKEN" \
  --repo project:PlantSCADA \
  --worktree /path/to/worktree \
  --sandbox-url http://127.0.0.1:18099 \
  --sandbox-container ignition-sandbox
```

Auto-detects Chromium from `--chrome`, `$PLAYWRIGHT_BROWSERS_PATH`, `~/.cache/ms-playwright`, or `PATH` (`google-chrome`, `chromium`, `chromium-browser`). Supports `--view`, `--viewports desktop,mobile`, `--docker --docker-image ...`, `--dry-run`, and `--out-dir`.

---

## AI Agent Integration (MCP Server, Skill & REST API)

Ignition 8.3 supports scoped API Tokens via `X-Ignition-API-Token`. On Ignition `8.3.11`, API tokens send `X-Ignition-API-Token: <name>:<key>` and require a custom Security Level (for example `Authenticated/GitStudioAgent` granted in Gateway `readPermissions`/`writePermissions`), since Ignition's `ApiTokenManager` ignores `Authenticated/Roles/*` on API keys.

### Zero-Dependency MCP Server (18 Hardened Tools)

Requires Node.js 22+ (zero `npm install`):

```json
{
  "mcpServers": {
    "ignition-git-studio": {
      "command": "node",
      "args": ["/path/to/ignition-git-studio/tools/git-studio-mcp.mjs"],
      "env": {
        "IGNITION_URL": "http://127.0.0.1:8088",
        "IGNITION_API_TOKEN": "<your-ignition-8.3-api-token>",
        "IGNITION_DEFAULT_REPO": "project:PlantSCADA"
      }
    }
  }
}
```

**Exposed tools (18):** `ignition_git_manifest`, `ignition_git_repos`, `ignition_git_claim_worktree`, `ignition_git_list_worktrees`, `ignition_git_list_worktree_files`, `ignition_git_read_worktree_file`, `ignition_git_write_worktree_file`, `ignition_git_delete_worktree_file`, `ignition_git_validate_worktree`, `ignition_git_merge_preview`, `ignition_git_renew_lease`, `ignition_git_commit_worktree`, `ignition_git_set_worktree_status`, `ignition_git_diff_worktree`, `ignition_git_semantic_diff`, `ignition_git_conflicts`, `ignition_git_list_visual_previews`, `ignition_git_upload_visual_preview`.

> By design, `promote_worktree`, `approve_worktree`, `allowInvalidJson`, `forceSensitive`, and `force` are **excluded** from MCP and CLI agent tools. Agents propose commits in isolated worktrees; humans review and promote.

### Reusable Agent Skill & CLI

Point Claude Code, Codex, Gemini, or any shell-capable agent to [`.agents/skills/ignition-git-studio/SKILL.md`](../.agents/skills/ignition-git-studio/SKILL.md). The bundled CLI helper is [`.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs`](../.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs), with full parameter details in [`.agents/skills/ignition-git-studio/references/api-and-mcp.md`](../.agents/skills/ignition-git-studio/references/api-and-mcp.md).

### Key REST Endpoints (`/data/git-studio/api/*`)

| Method & Path | Minimum Role | Purpose |
| --- | --- | --- |
| `GET /agent/manifest` | Any | Module version (`0.5.1`), allowed `repoIds`, auth header, worktrees dir, routes |
| `GET /agent/worktrees?repoId=...` | Any (`AGENT` owner-filtered) | Linked worktrees, metadata, `aheadOfBase`, changed resources, 3-way `mergePreview` |
| `POST /agent/worktree/claim` | Any | Claim isolated branch and leased worktree with optional `reservedResources` |
| `GET /agent/worktree/files` | Any (`AGENT` owner-only) | Paginated safe file list (`prefix`, `offset`, `limit` 1–500) |
| `GET/POST /agent/worktree/file` | Any (`AGENT` owner-only) | Read/atomic UTF-8 write (`512 KiB` cap, allowlist, validator, secret scan) |
| `POST /agent/worktree/delete-file` | Any (`AGENT` owner-only) | Delete allowed Ignition file (`expectedHeadSha` guard) |
| `GET /agent/worktree/validate` | Any (`AGENT` owner-only) | Structural Ignition validation and secret scanning |
| `GET /agent/worktree/merge-preview` | Any (`AGENT` owner-only) | Off-live JGit 3-way merge preview and sibling overlap check |
| `POST /agent/worktree/renew-lease` | Any (`AGENT` owner-only) | Extend lease expiration timestamp |
| `POST /agent/worktree/commit` | Any (`AGENT` owner-only) | Validate, secret-scan, and commit (`markReady`, clears prior approval) |
| `POST /agent/worktree/status` | Any (`AGENT` owner-only) | Update status (`WORKING`, `READY`, `ABANDONED`; cannot set `MERGED`) |
| `GET /agent/worktree/previews` | Any (`AGENT` owner-only) | List visual preview captures with dynamic `stale` flag |
| `GET /agent/worktree/preview-image` | Any (`AGENT` owner-only) | Stream `image/png` (`id`, `kind=before\|after\|diff`, `no-store`, `nosniff`) |
| `GET /agent/worktree/preview-image-data` | Any (`AGENT` owner-only) | Base64 PNG payload for Designer Swing RPC |
| `POST /agent/worktree/preview` | Any (`AGENT` owner-only) | Upload Before/After/Diff PNGs & QA metrics (`4 MiB` body, `1.5 MiB`/PNG) |
| `POST /agent/worktree/preview/delete` | Any (`AGENT` owner-only) | Delete one capture or all captures for a worktree |
| `POST /agent/worktree/approve` | `REVIEWER`, `ADMIN` | SHA-bound approval after clean validation, secret scan, and merge preview |
| `POST /agent/worktree/promote` | `RELEASER`, `ADMIN` | Transactional merge of immutable `approvedSha` + backup ref + rollback |
| `GET/POST /ssh/known-hosts*` | `ADMIN` | Manage pinned SSH host keys (`StrictHostKeyChecking=yes`) |

---

## Security & Governance Model

| Role | Typical Caller | Allowed Actions |
| --- | --- | --- |
| `AGENT` | API token (`X-Ignition-API-Token`) or scoped agent actor | Claim and mutate only **owned** leased worktrees on allowed project repos; run validation, merge preview, commits, and upload visual previews. Cannot access `gateway-data`, resolve conflicts, approve, promote, or edit SSH keys/hosts by default. |
| `REVIEWER` | Authenticated Designer / WebUI engineer | Inspect all worktrees, conflicts, and diffs; issue SHA-bound approvals (`agent.approve`) on clean, `READY`, secret-free commits. |
| `RELEASER` | Release engineer | Promote exact `approvedSha` via transactional merge (`mode=merge`) with automatic backup ref under `refs/git-studio/backups/*` and compensating rollback on failure. |
| `ADMIN` | Gateway administrator | Full repository, SSH key, and `known_hosts` management. |

Additional controls enforced across REST and RPC:
- **Deny-by-default `AccessPolicy`:** Unmapped or unknown actions fail closed (`403 RBAC_DENIED`).
- **Real Designer RPC Identity:** `GatewayGitStudioRpc` extracts authenticated username, roles, and remote address from `RpcDelegate.session()`; null or invalid sessions fail closed with security audit records.
- **Worktree Ownership, Leases & Optimistic Concurrency:** Explicit `repoId` required on every repo-scoped call; owner enforcement (`403 WORKTREE_OWNERSHIP_DENIED`), lease expiration (`409 LEASE_EXPIRED`), and `expectedHeadSha` guards (`409 STALE_REVISION`).
- **Structural Validation & Secret Scanning:** `IgnitionResourceValidator` enforces Ignition JSON integrity (`resource.json`, `project.json`, Perspective `view.json` / `page-config/config.json`, `tags.json` / UDT `typeId`, Named Queries). `SecretContentScanner` blocks private keys, tokens, JWTs, URL credentials, and hardcoded secrets with redacted previews only.
- **Network & SSH Hardening:** `StrictHostKeyChecking=yes` with pinned `known_hosts`. Remote URLs block `git://`, `ext::`, `file://`, plain `http://`, loopback, link-local, metadata, and RFC1918/ULA ranges by default. Bounded request bodies (`64 KiB` default, `768 KiB` writes/resolves, `4 MiB` preview uploads) and per-repo read/write locks.
- **Ignition `AuditProfile` Logging:** Records security-relevant actions, approvals, promotions, and rollbacks to Ignition's configured audit profile.

### JVM Policy Properties (`ignition.conf`)

```properties
-Dgitstudio.protectedMode=true
-Dgitstudio.protectedModes=prod,production
-Dgitstudio.adminRoles=...
-Dgitstudio.releaserRoles=...
-Dgitstudio.reviewerRoles=...
-Dgitstudio.adminActors=...
-Dgitstudio.releaserActors=...
-Dgitstudio.reviewerActors=...
-Dgitstudio.agentActors=...
-Dgitstudio.blockApiTokenPromote=true
-Dgitstudio.allowApiTokenPrivileged=false
-Dgitstudio.allowAgentGatewayData=false
-Dgitstudio.agentAllowedRepos=project:PlantSCADA
-Dgitstudio.requireIndependentReviewer=true
-Dgitstudio.allowLegacyPromoteModes=false
-Dgitstudio.worktreeLeaseSeconds=14400
-Dgitstudio.maxWorktreesPerRepo=16
-Dgitstudio.allowedRemoteHosts=...
-Dgitstudio.allowInsecureHttp=false
-Dgitstudio.allowLocalFileRemotes=false
-Dgitstudio.allowPrivateRemotes=false
```

---

## Building, Testing & Code Signing

Requirements: **JDK 17+**, **Node.js 22+**, and **npm**.

```bash
# Typecheck and build Gateway & standalone WebUI bundles
cd web-ui && npm ci && npm run typecheck && npm run build && npm run build:standalone && cd ..

# Run all Java unit/UI tests (:common, :gateway, :designer) and package .modl
./gradlew clean test build

# Run MCP, CLI, and png-diff tests
node --test tools/git-studio-clients.test.mjs
```

Current automated suite: **163/163 passing** (`:common` 22, `:gateway` 48, `:designer` 88, Node 5).

### Generating a Self-Signed Certificate & Signing `.modl`

Credentials are always written **outside** the repository (default `$HOME/.config/ignition-git-studio/signing`, `0700`/`0600` permissions):

```bash
./scripts/generate-signing-cert.sh --out-dir "$HOME/.config/ignition-git-studio/signing"
source "$HOME/.config/ignition-git-studio/signing/signing.env"
./gradlew clean test build -PsignModl=true
```

Signed artifact output: `build/IgnitionGitStudio.modl` (unsigned build is emitted alongside as `build/IgnitionGitStudio.unsigned.modl`). To sign with a commercial CA code-signing certificate, pass the same Gradle properties or `IGNITION_SIGNING_*` env vars:

```bash
./gradlew clean test build -PsignModl=true \
  -Pignition.signing.keystoreFile=/path/to/keystore.p12 \
  -Pignition.signing.keystorePassword=... \
  -Pignition.signing.certFile=/path/to/cert.p7b \
  -Pignition.signing.certAlias=... \
  -Pignition.signing.certPassword=...
```
