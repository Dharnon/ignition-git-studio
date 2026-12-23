# Ignition Git Studio

**VS Code–grade Git workbench for Ignition 8.3** — built for **human engineers in the Designer** and **parallel AI coding agents** (Claude, Codex, Gemini, MCP clients) using isolated Git Worktrees, semantic diffs, and real Perspective visual previews.

[![Ignition 8.3+](https://img.shields.io/badge/Ignition-8.3%2B-308cda)](https://inductiveautomation.com/ignition/)
[![Release v0.5.0](https://img.shields.io/badge/release-v0.5.0-2f855a)](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)
[![Signed .modl](https://img.shields.io/badge/.modl-signed-0d9488)](#building-testing--code-signing)
[![Free & Maker Compatible](https://img.shields.io/badge/Edition-Free%20%26%20Maker-6366f1)](https://inductiveautomation.com/ignition/maker-edition)

![Ignition Git Studio running natively inside Ignition 8.3.6 Gateway — Visual Perspective side-by-side diff](./docs/screenshots/gateway-visual-sidebyside.png)

> Recommended runtime: **Ignition 8.3.11+** (built against SDK `8.3.11`, remediating CVE-2026-114938). `requiredIgnitionVersion` remains `8.3.0` for lab compatibility; Gateways older than `8.3.11` log a startup warning automatically.

---

## Why Ignition Git Studio?

| Capability | Ignition 8.3 native files | Legacy 8.1 Git modules | Direct-to-live AI MCP scripts | **Ignition Git Studio** |
| --- | :---: | :---: | :---: | :---: |
| Multi-branch commit graph in Gateway & Designer | — | Basic | — | **Yes** |
| Isolated Git Worktrees (pure Java / JGit 7.1, no `git` CLI required) | — | — | — | **Yes** |
| Perspective `view.json` Before/After visual PNG diff + wireframe fallback | — | — | — | **Yes** |
| Hierarchical semantic diff (Perspective views, Tags/UDTs, 8.3 JSON) | — | — | — | **Yes** |
| 3-pane visual conflict resolver with live JSON validation & secret scan | — | Text only | — | **Yes** |
| Deny-by-default RBAC, SHA-bound approval, backup ref & rollback | — | — | Risky (live edits) | **Yes** |
| Hardened remote MCP server (18 tools, no live-promote bypass) | — | — | Unbounded | **Yes** |

---

## Visual Tour

### WebUI — Interactive Curtain Slider (Light Mode)
Drag or scrub with the keyboard to compare Before and After Perspective renders. Clean header labels stay completely outside the image frame.

![Gateway WebUI Curtain Slider diff in Light Mode](./docs/screenshots/gateway-visual-slider.png)

### WebUI — Pixel Diff Inside Ignition 8.3 Gateway (Dark Mode)
Highlights changed pixels in magenta (`#F43F5E`) with viewport presets (`Desktop` / `Mobile`), stale-SHA warnings, and a compact QA metrics strip (`% changed`, overflow, console errors, quality warnings, render time).

![Gateway WebUI Pixel Diff inside Ignition 8.3.6](./docs/screenshots/gateway-visual-diff.png)

### Designer — Visual Perspective Diff
Native Swing / Java2D visual diff embedded directly inside the Ignition Designer workbench with the same `Visual | Semantic | Split | Unified` controls and QA strip.

![Designer Swing Visual Diff (Dark Mode)](./docs/screenshots/designer-visual-diff-dark.png)

### Designer — Semantic Diff & Agent Worktree Review
Inspect human-readable component, property, binding, and Tag/UDT changes before approving or promoting an agent worktree to the live Gateway.

![Designer Workbench Semantic Diff (Dark Mode)](./docs/screenshots/designer-workbench-dark.png)

### Designer — 3-Pane Merge Conflict Resolver
Compare **Ours**, **Theirs**, and editable **Result** side by side with inline conflict markers, live JSON validation, secret scanning, and explicit merge completion/abort controls.

![Designer 3-Pane Conflict Resolver (Dark Mode)](./docs/screenshots/designer-conflict-resolver-dark.png)

---

## Key Capabilities

- **Dual Native Interfaces (Gateway React WebUI + Designer Workbench):** Matches Ignition 8.3's dark slate shell with zero outer scrollbars and clean Trial Mode banner clearance. Inside Designer, docks to `DOCK_SIDE_WEST` as a compact sidebar below `760px` and expands into a full 3-pane workbench at `760px+` (or pop-out windows with live post-merge sync).
- **Isolated Agent Worktrees (Pure Java / JGit 7.1):** Multiple AI agents or engineers edit separate leased branches simultaneously without modifying the live project tree or requiring a local `git` binary.
- **Visual Perspective Preview (Before / After):** Captures real Ignition 8.3 Perspective views via headless Chromium CDP (`Side by side`, `Slider`, `Pixel diff`), stores PNGs outside Git under `<worktreeAdminDir>/git-studio-previews/<captureId>/` (8-byte PNG signature check, `1.5 MiB` per image, `4 MiB` upload body cap, dynamic `stale` flag), and falls back instantly to a **structural wireframe layout preview** when captures are absent.
- **Hierarchical Semantic Diff:** Understands Perspective `children[]` trees, component properties/bindings, `tags.json` and UDT `typeId` hierarchies, manifests, and Ignition 8.3 JSON resources.
- **Remote Worktree File API:** Agents on any host can list (paginated), read, atomically write, and delete allowed Ignition files over HTTPS/HTTP without Docker bind-mounts or filesystem access to the Gateway.
- **SSH Ed25519 & PR Compare Links:** Encrypted key storage via `SystemEncryptionService`, `StrictHostKeyChecking=yes` with `ADMIN`-managed `known_hosts`, separate `forceWithLease` vs safety `force`, and one-click PR/MR compare links for GitHub, GitLab, Bitbucket, Azure DevOps, and Gitea.
- **Fail-Closed Designer Reload:** Verifies unsaved Designer project state on the Swing EDT before invoking `IgnitionDesigner.updateProject()`, blocking reload whenever state is dirty or unknown.

---

## Quickstart

### 1. Browser-Only Interactive Preview (No Ignition Required)

Download `ignition-git-studio-v0.5.0-bundle.zip` from [GitHub Releases](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0), extract it, and open `preview/index.html` in any browser — or build it from source:

```bash
cd web-ui && npm ci && npm run build:standalone
# Open web-ui/dist-standalone/index.html
```

### 2. Disposable Docker Gateway (Ignition 8.3.11+, Signed `.modl`)

The release `IgnitionGitStudio.modl` is signed with the RungSmith code-signing certificate — **no `-Dignition.allowunsignedmodules=true` flag is required**.

```bash
mkdir -p ./modules ./git-worktrees
# Place IgnitionGitStudio.modl (from GitHub Releases or build/) into ./modules/

docker run -d --name ignition-git-studio \
  -p 9088:8088 \
  -e ACCEPT_IGNITION_EULA=Y \
  -e GATEWAY_ADMIN_USERNAME=admin \
  -e GATEWAY_ADMIN_PASSWORD=change-me-now \
  -e IGNITION_EDITION=standard \
  -v "$(pwd)/modules/IgnitionGitStudio.modl:/usr/local/bin/ignition/user-lib/modules/IgnitionGitStudio.modl:ro" \
  -v "$(pwd)/git-worktrees:/git-worktrees" \
  inductiveautomation/ignition:8.3.11
```

Open `http://127.0.0.1:9088/app/platform/git-studio` after commissioning and trust the **RungSmith Ignition Git Studio** certificate once under **Platform → System → Modules** when prompted.

> **Important Docker note:** Do **not** set `GATEWAY_MODULES_ENABLED` to a restricted list (such as `perspective,sfc`) when mounting third-party `.modl` files directly into `user-lib/modules/`. Ignition 8.3 disables any module omitted from that list.

### 3. Install on an Existing Ignition 8.3 Gateway

1. Download `IgnitionGitStudio.modl` and verify its SHA-256 against `SHA256SUMS.txt` from [Releases](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.0).
2. Navigate to **Platform → System → Modules → Install or Upgrade a Module**.
3. Upload `IgnitionGitStudio.modl` and accept the certificate prompt (`RungSmith Ignition Git Studio`).
4. Open **Platform → Git Studio** in the Gateway WebUI, or open the **Git Studio** dock panel inside the Ignition Designer.

---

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

Ignition 8.3 supports scoped API Tokens via `X-Ignition-API-Token`.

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

Point Claude Code, Codex, Gemini, or any shell-capable agent to [`.agents/skills/ignition-git-studio/SKILL.md`](./.agents/skills/ignition-git-studio/SKILL.md). The bundled CLI helper is [`.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs`](./.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs), with full parameter details in [`.agents/skills/ignition-git-studio/references/api-and-mcp.md`](./.agents/skills/ignition-git-studio/references/api-and-mcp.md).

### Key REST Endpoints (`/data/git-studio/api/*`)

| Method & Path | Minimum Role | Purpose |
| --- | --- | --- |
| `GET /agent/manifest` | Any | Module version (`0.5.0`), allowed `repoIds`, auth header, worktrees dir, routes |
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

---

## Compatibility & Current Status

- **Ignition runtime:** Built against SDK `8.3.11` (`requiredIgnitionVersion` `8.3.0`). **8.3.11+** is strongly recommended for production due to CVE-2026-114938; older Gateways log a startup warning.
- **Verified end-to-end:** Linux host + Docker `inductiveautomation/ignition:8.3.6` (signed `.modl` loaded without `-Dignition.allowunsignedmodules=true`, real Perspective Chromium renders, API/RBAC/audit checks, Designer headless Swing UI snapshot suite).
- **Pending external items:**
  - **Windows Gateway QA:** Not yet executed on a Windows Ignition Gateway host.
  - **CA Code-Signing Certificate:** Current release `.modl` is signed with a self-signed RungSmith RSA-3072 certificate (5-year validity, trusted once on install) until a commercial CA certificate is configured.
  - **GitHub Actions CI:** Ready at [`docs/ci.workflow.yml`](./docs/ci.workflow.yml) (needs to be moved to `.github/workflows/ci.yml` from a session with GitHub `workflow` scope).

---

## License

Licensed under the **Apache License, Version 2.0**. See [LICENSE](./LICENSE), [NOTICE](./NOTICE), and [THIRD-PARTY-LICENSES.md](./THIRD-PARTY-LICENSES.md).
