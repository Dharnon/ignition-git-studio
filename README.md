# Ignition Git Studio (v0.5.0)

**VS Code / T3 Code–style Git workbench for Ignition 8.3** — built for **both human engineers in the Designer** and **parallel AI coding agents** (Claude, Codex, Gemini, Rungsmith, T3 Code) using isolated Git Worktrees.

Recommended runtime: **Ignition 8.3.11+** (SDK `8.3.11`, CVE-2026-114938 / Java4Shell remediation; `requiredIgnitionVersion` remains `8.3.0` for lab testing, and Gateways older than `8.3.11` log a startup warning). Free and Maker Edition compatible (`io.rungsmith.ignition.gitstudio`).

---

## What's New in v0.5.0

- **Visual Perspective Preview (Before / After) in Designer & Gateway WebUI:**
  - `Visual | Semantic | Split | Unified` diff mode for Perspective `view.json` resources in both React WebUI (`PerspectiveVisualDiff.tsx`) and Designer Swing (`PerspectiveVisualDiffPanel.java`).
  - Supports real headless Chromium + Ignition 8.3 Perspective PNG captures (`Side by side`, interactive draggable/keyboard `Slider`, and `Pixel diff` with magenta change highlights), `Desktop` (`1366×768`) / `Mobile` (`390×844`) viewports, stale-SHA warning banners when a new commit invalidates an older capture, and a compact QA strip (`% changed`, `overflow`, `console errors`, `quality warnings`, render time).
  - Falls back to an instant **structural wireframe layout preview** (Added/Modified/Removed highlights) when no PNG capture has been uploaded yet.
  - Previews are stored outside Git under `<worktreeAdminDir>/git-studio-previews/<captureId>/` with strict 8-byte PNG signature validation, `1.5 MiB` per-image cap (`4 MiB` body cap), owner-only agent access, lease/SHA guards, and automatic cleanup with the worktree.
- **Zero-Dependency Headless Preview Runner (`tools/git-studio-preview.mjs` + `tools/png-diff.mjs`):**
  - Renders `igs-preview-before` and `igs-preview-after` synthetic Perspective projects (zero PLC/OPC/DB connections) via Chromium CDP, computes pixel diffs (`node:zlib` pure Node.js 22+), and uploads captures to Git Studio.
- **Signed `.modl` Builds (No `-Dignition.allowunsignedmodules=true` Required):**
  - Includes `scripts/generate-signing-cert.sh` to create a 3072-bit RSA self-signed code-signing certificate outside the repository (`$HOME/.config/ignition-git-studio/signing`), plus Gradle `signModule` support via `-Pignition.signing.*` properties or `IGNITION_SIGNING_*` environment variables.
  - Users trust the RungSmith certificate once during commissioning or module install, or replace it with a CA code-signing certificate using the exact same Gradle task.

---

## Security & Hardening in v0.4.1

- **Deny-by-Default Authorization Matrix (`AccessPolicy`):**
  - Every REST and RPC action is mapped to explicit roles (`AGENT`, `REVIEWER`, `RELEASER`, `ADMIN`); unknown/unmapped actions fail closed (`403 RBAC_DENIED`).
  - API-token callers (`X-Ignition-API-Token`, or `Authorization` without a `WebUiSession`) are confined strictly to `AGENT` by default and cannot promote, approve, merge, checkout, edit SSH keys/hosts, or access `gateway-data` (`-Dgitstudio.allowAgentGatewayData=true` opts in).
- **Verified Designer RPC Identity (`GatewayGitStudioRpc`):**
  - Replaced the hardcoded `"designer"` actor with real `RpcDelegate.session()` / `RpcDelegate.projectName()` extraction (`SESSION_USERNAME` / `AuthenticatedUser`, `User.getRoles()`, `SESSION_REMOTE_ADDR`). Null, invalid, non-Designer, or blank-user sessions fail closed with security audit records.
- **Worktree Isolation, Explicit `repoId`, Ownership & Leases:**
  - `repoId` is required on every repo-scoped REST, RPC, MCP, and CLI call (no silent fallback to `gateway-data`).
  - Each claimed worktree records `ownerPrincipal`, `worktreeId`, `baseSha`, `leaseExpiresEpochSeconds`, and optional `reservedResources`. Agents can only list/read/edit/validate/commit/diff worktrees they own (`403 WORKTREE_OWNERSHIP_DENIED`), expired leases block mutations (`409 LEASE_EXPIRED`), and `expectedHeadSha` enforces optimistic concurrency (`409 STALE_REVISION`).
- **SHA-Bound Approval & Transactional Promotion with Rollback:**
  - `POST /api/agent/worktree/approve` (`REVIEWER`/`ADMIN`) binds approval to the exact clean, `READY`, validated, secret-free, conflict-free `headSha` (edits/commits/`WORKING`/`ABANDONED` invalidate approval immediately).
  - `POST /api/agent/worktree/promote` (`RELEASER`/`ADMIN`, `mode=merge` only by default) re-validates and re-scans at promote time, requires `approvedSha == headSha`, writes a pre-promotion backup ref under `refs/git-studio/backups/*`, merges the immutable `approvedSha` (not a mutable branch name), and runs compensating `resetHard` + rescan rollback on failure (`500 PROMOTE_ROLLED_BACK`).
  - Legacy `import`/`switch` promote modes and `worktree.importResource` are disabled by default (`400 PROMOTE_MODE_DISABLED` unless `-Dgitstudio.allowLegacyPromoteModes=true`).
- **Strict Ignition Resource Validation & Secret Content Scanning:**
  - `IgnitionResourceValidator` validates strict JSON syntax, `resource.json` (including sibling files), `project.json`, Perspective `view.json` / `page-config/config.json`, `tags.json` / UDT `typeId`, and Named Query directories; agent writes are restricted to an Ignition resource path allowlist.
  - `SecretContentScanner` scans writes, staging, commits, manual conflict resolutions, approvals, and promotions for private keys, tokens, JWTs, URL credentials, and hardcoded secrets (returning redacted previews only; no bypass).
  - Draft incomplete JSON edits are only optional on `WORKING` worktrees via `allowDraftInvalidJson` (removed from MCP/CLI and rejected on `conflicts.resolve`, `agent.commit`, `agent.approve`, and `agent.promote`).
- **Fail-Closed Designer Reload, 3-Way Merge Preview, Network/SSH & Scale Controls:**
  - `DesignerProjectReloader` treats null/error/negative unsaved counts as `UNKNOWN` and blocks reload fail-closed, re-checking on the Swing EDT immediately before `updateProject()`.
  - Off-live JGit in-core 3-way merge preview (`GET /api/agent/worktree/merge-preview`) detects real conflicts and active sibling resource overlaps without touching the live tree.
  - SSH enforces `StrictHostKeyChecking=yes` with `ADMIN`-managed `known_hosts` (`/api/ssh/known-hosts*`). Remote URLs block `git://`, `ext::`, `file://`, plain `http://`, loopback, link-local, metadata, and RFC1918/ULA addresses by default.
  - Bounded request bodies (`768 KiB` for write/resolve/import, `64 KiB` default → HTTP `413`), per-repo `ReentrantReadWriteLock`, and paginated `WorktreeFiles.list` (`offset`, `limit`, max 5000 walked entries, extension-based binary hint without reading file contents).
- **License & CI:**
  - Complete official Apache License 2.0 (`LICENSE`), `NOTICE`, `THIRD-PARTY-LICENSES.md`, and `docs/ci.workflow.yml` (move to `.github/workflows/ci.yml` when pushing with GitHub `workflow` scope or SSH).

### Core Capabilities (v0.1–v0.4)

- **VS Code Left Sidebar & Responsive Designer Workbench (`DOCK_SIDE_WEST`):** compact sidebar below `760px`, full 3-pane workbench at `760px+` or popped out via **Expand**, bottom **StatusBar quick-switcher**, live pop-out review sync, and fail-closed `IgnitionDesigner.updateProject()` reload.
- **Visual Merge Conflict Resolver:** 3-pane **Ours** / **Theirs** / editable **Result** with live JSON validation, secret scanning, marker highlighting, **Accept Ours**, **Accept Theirs**, **Save Manual**, **Complete Merge**, and **Abort Merge**.
- **Hierarchical Tags / UDTs & Perspective Semantic Diff:** structured diffs for Perspective views, `tags.json`/UDTs, manifests, and 8.3 JSON config.
- **SSH Authentication (Ed25519) & Trusted Hosts (`known_hosts`):** encrypted key storage via `SystemEncryptionService`, compatible with both **JGit 7.1** (Apache SSHD) and **Native Git CLI**.
- **Push & PR Compare Links:** compare/PR/MR URLs for **GitHub**, **GitLab**, **Bitbucket**, **Azure DevOps**, and **Gitea** with `forceWithLease` separated from safety `force`.

---

## AI Agent Integration (Skill + REST + MCP Server v0.4.1)

Ignition 8.3's `PermissionType.READ` / `PermissionType.WRITE` supports **API Tokens** via header `X-Ignition-API-Token`.

### Reusable Agent Skill (`ignition-git-studio`)

Point Claude Code, Codex, Gemini/Antigravity, or any shell-capable agent to [`.agents/skills/ignition-git-studio/SKILL.md`](./.agents/skills/ignition-git-studio/SKILL.md). The bundled zero-dependency CLI helper is [`.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs`](./.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs).

### Key REST Endpoints (`/data/git-studio/api/*`)

| Method & Path | Role | Purpose |
|---|---|---|
| `GET /agent/manifest` | Any | Module version (`0.5.0`), allowed `repoIds`, auth header, worktrees dir, and routes |
| `GET /agent/worktrees?repoId=...` | Any (owner-filtered for `AGENT`) | Linked worktrees, metadata, `aheadOfBase`, changed resources, and 3-way `mergePreview` |
| `POST /agent/worktree/claim` | Any | Claim isolated branch & owned worktree with lease and optional `reservedResources` |
| `GET /agent/worktree/files` | Any (owner for `AGENT`) | Paginated non-sensitive file listing (`prefix?`, `offset?`, `limit?`) |
| `GET /agent/worktree/file` | Any (owner for `AGENT`) | Read UTF-8 file (512 KiB cap) |
| `POST /agent/worktree/file` | Any (owner for `AGENT`) | Atomic UTF-8 write (allowlist + secret scan + strict Ignition validation; optional `expectedHeadSha`) |
| `POST /agent/worktree/delete-file` | Any (owner for `AGENT`) | Delete an allowed Ignition file (optional `expectedHeadSha`) |
| `GET /agent/worktree/validate` | Any (owner for `AGENT`) | Validate changed Ignition resources and scan for secrets |
| `GET /agent/worktree/merge-preview` | Any (owner for `AGENT`) | Off-live 3-way merge preview and sibling overlap check |
| `POST /agent/worktree/renew-lease` | Any (owner for `AGENT`) | Extend worktree lease expiration |
| `POST /agent/worktree/commit` | Any (owner for `AGENT`) | Validate, secret-scan, and commit worktree changes (`markReady?`, clears approval) |
| `POST /agent/worktree/status` | Any (owner for `AGENT`; no `MERGED`) | Update status (`WORKING`, `READY`, `ABANDONED`) and optional note |
| `POST /agent/worktree/approve` | `REVIEWER`, `ADMIN` | SHA-bound approval after validation, secret scan, and clean merge preview |
| `POST /agent/worktree/promote` | `RELEASER`, `ADMIN` (no API token by default) | Promote exact approved commit (`mode=merge`), backup ref, rescan, rollback on failure |
| `GET /agent/worktree/previews` | Any (owner for `AGENT`) | List visual Perspective preview captures (`resourcePath?`, dynamic `stale` flag) |
| `GET /agent/worktree/preview-image` | Any (owner for `AGENT`) | Stream raw `image/png` (`id`, `kind=before\|after\|diff`, `no-store`, `nosniff`) |
| `GET /agent/worktree/preview-image-data` | Any (owner for `AGENT`) | Return base64 `VisualPreviewImageData` for Designer Swing RPC |
| `POST /agent/worktree/preview` | Any (owner for `AGENT`) | Upload Before/After/Diff PNG captures & QA metrics (4 MiB body, 1.5 MiB/PNG) |
| `POST /agent/worktree/preview/delete` | Any (owner for `AGENT`) | Delete one capture (`id`) or all captures for a worktree |
| `GET /ssh/known-hosts` · `POST /ssh/known-hosts/add` · `POST /ssh/known-hosts/remove` | `ADMIN` | Manage pinned SSH host keys (`StrictHostKeyChecking=yes`) |
| `GET /diff/semantic` · `GET /conflicts` · `GET /pr/link` | Human / scoped `AGENT` | Semantic diff, conflict resolution, and PR compare links |

### Zero-Dependency MCP Server (`tools/git-studio-mcp.mjs` v0.5.0)

Requires Node.js 22+ (no `npm install` needed).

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

**18 hardened tools exposed** (promotion, `allowInvalidJson`, and `forceSensitive` are intentionally excluded from agent MCP): `ignition_git_manifest`, `ignition_git_repos`, `ignition_git_claim_worktree`, `ignition_git_list_worktrees`, `ignition_git_list_worktree_files`, `ignition_git_read_worktree_file`, `ignition_git_write_worktree_file`, `ignition_git_delete_worktree_file`, `ignition_git_validate_worktree`, `ignition_git_merge_preview`, `ignition_git_renew_lease`, `ignition_git_commit_worktree`, `ignition_git_set_worktree_status`, `ignition_git_diff_worktree`, `ignition_git_semantic_diff`, `ignition_git_conflicts`, `ignition_git_list_visual_previews`, `ignition_git_upload_visual_preview`.

### Headless Visual Perspective Preview Runner

```bash
node tools/git-studio-preview.mjs \
  --url http://127.0.0.1:8088 \
  --token "$IGNITION_API_TOKEN" \
  --repo project:PlantSCADA \
  --worktree /path/to/worktree \
  --sandbox-url http://127.0.0.1:18099 \
  --sandbox-container ignition-sandbox
```

---

## Building, Testing & Signing

```bash
# Run unit tests (:common, :gateway, :designer), build React WebUI bundle, and package unsigned .modl
./gradlew clean test build

# Run MCP, CLI, and png-diff tests
node --test tools/git-studio-clients.test.mjs
```

Generate a RungSmith self-signed code-signing certificate outside the repository (no `-Dignition.allowunsignedmodules=true` required):

```bash
./scripts/generate-signing-cert.sh --out-dir "$HOME/.config/ignition-git-studio/signing"
source "$HOME/.config/ignition-git-studio/signing/signing.env"
./gradlew clean test build -PsignModl=true
```

Output signed module: `build/IgnitionGitStudio.modl` (`version 0.5.0`). Replace with a CA code-signing certificate at any time by passing `-Pignition.signing.*` or setting the `IGNITION_SIGNING_*` env vars:

```bash
./gradlew clean test build -PsignModl=true \
  -Pignition.signing.keystoreFile=/path/to/keystore.p12 \
  -Pignition.signing.keystorePassword=... \
  -Pignition.signing.certFile=/path/to/cert.p7b \
  -Pignition.signing.certAlias=... \
  -Pignition.signing.certPassword=...
```

---

## JVM Policy & Safety Properties (`ignition.conf`)

- `-Dgitstudio.protectedMode=true` / `-Dgitstudio.protectedModes=prod,production`
- `-Dgitstudio.adminRoles=...`, `-Dgitstudio.releaserRoles=...`, `-Dgitstudio.reviewerRoles=...`
- `-Dgitstudio.adminActors=...`, `-Dgitstudio.releaserActors=...`, `-Dgitstudio.reviewerActors=...`, `-Dgitstudio.agentActors=...` (legacy `-Dgitstudio.promoteActors=...` maps to `RELEASER`)
- `-Dgitstudio.blockApiTokenPromote=true` (default `true`)
- `-Dgitstudio.allowApiTokenPrivileged=false` (default `false`)
- `-Dgitstudio.allowAgentGatewayData=false` (default `false`)
- `-Dgitstudio.agentAllowedRepos=project:PlantSCADA,...` (optional allowlist)
- `-Dgitstudio.requireIndependentReviewer=true` (block self-approval)
- `-Dgitstudio.allowLegacyPromoteModes=false` (default `false`)
- `-Dgitstudio.worktreeLeaseSeconds=14400` · `-Dgitstudio.maxWorktreesPerRepo=16`
- `-Dgitstudio.allowedRemoteHosts=...` · `-Dgitstudio.allowInsecureHttp=false` · `-Dgitstudio.allowLocalFileRemotes=false` · `-Dgitstudio.allowPrivateRemotes=false`

---

## License

Licensed under the Apache License, Version 2.0. See [LICENSE](./LICENSE), [NOTICE](./NOTICE), and [THIRD-PARTY-LICENSES.md](./THIRD-PARTY-LICENSES.md).
