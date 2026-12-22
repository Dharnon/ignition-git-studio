# Ignition Git Studio (v0.4.0)

**VS Code / T3 Code–style Git workbench for Ignition 8.3** — built for **both human engineers in the Designer** and **parallel AI coding agents** (Claude, Codex, Gemini, Rungsmith, T3 Code) using isolated Git Worktrees.

Runs cleanly inside **Ignition 8.3.0+** (verified end-to-end on real **Ignition 8.3.6 Docker** with **zero `git` CLI installed** and on the **real graphical Ignition 8.3.6 Designer**). Free and Maker Edition compatible (`io.rungsmith.ignition.gitstudio`).

---

## Highlights in v0.4.0

- **Remote Worktree File Editing (No Docker Bind-Mounts Required)**
  - New REST routes (`GET /agent/worktree/files`, `GET/POST /agent/worktree/file`, `POST /agent/worktree/delete-file`), **14 MCP tools**, and updated CLI subcommands (`files`, `read-file`, `write-file`, `delete-file`) let remote agents inspect and edit linked worktrees entirely over HTTP with sensitive/reserved path blocks and a 512 KiB per-file cap.
- **Hierarchical Tags / UDTs Semantic Diff & JSON Validation**
  - `SemanticIgnitionDiff` now indexes `tags[]` hierarchically by `name` across folders and UDT instances alongside Perspective `view.json`, manifests, and 8.3 JSON config.
  - Client- and server-side strict JSON syntax validation blocks malformed writes and manual conflict resolutions with `INVALID_JSON` (inline error bar with line/column in WebUI and Designer; no Force override).
- **Enterprise Audit & RBAC Controls**
  - Logs Git Studio operations to Ignition's `AuditProfile` (`AuditRecordBuilder` / `AuditStatus`).
  - Configurable promotion/live-mutation RBAC policy via JVM properties (`-Dgitstudio.promoteActors`, `-Dgitstudio.blockApiTokenPromote`), returning HTTP `403 RBAC_DENIED` with no Force bypass.
  - Cleanly separates `forceWithLease` (explicit remote push option) from safety-modal `force`.
- **Designer Pop-Out Live Sync**
  - Popped-out `AgentWorktreeReviewPanel` windows stay synchronized after `Apply & Merge to Live`, refreshes, and Gateway push notifications while preserving the selected resource and draft note/message.
- **UX/UI Overhaul (`product-design-rules`)**
  - Sentence-case typography, flat borderless pills/badges/secondary buttons, restrained `#21272a` / `#308cda` Ignition 8.3.6 dark palette, custom flat `<Select />` component replacing all native `<select>` elements, Phosphor icons with zero decorative Unicode glyphs, minimal scrollbars (6 px WebUI, 7 px Designer), and spike-free continuous SVG commit graph rails with row-matched merge halos.

### Core Capabilities (v0.1–v0.3)

- **VS Code Left Sidebar & Responsive Designer Workbench (`DOCK_SIDE_WEST`):** compact sidebar below `760px`, full 3-pane workbench at `760px+` or popped out via **Expand**, bottom **StatusBar quick-switcher**, and automatic `IgnitionDesigner.updateProject()` reload when clean.
- **Visual Merge Conflict Resolver:** 3-pane **Ours** / **Theirs** / editable **Result** with live JSON validation, marker highlighting, **Accept Ours**, **Accept Theirs**, **Save Manual**, **Complete Merge**, and **Abort Merge**.
- **SSH Authentication (Ed25519):** generate or import keys encrypted via `SystemEncryptionService`, working on both **JGit 7.1** (Apache SSHD) and **Native Git CLI**.
- **Push & PR Compare Links:** one-click compare/PR/MR URLs for **GitHub**, **GitLab**, **Bitbucket**, **Azure DevOps**, and **Gitea**.
- **First-Class Pure-Java Worktrees & Safety Guards:** linked `gitrepository-layout(5)` worktrees compatible with native `git worktree`, sensitive-file staging guards, connected-Designer confirmation, protected deployment modes, and live Gateway `requestScan()`.

---

## AI Agent Integration (Skill + REST + MCP Server v0.4.0)

Ignition 8.3's `PermissionType.READ` / `PermissionType.WRITE` supports **API Tokens** out of the box via header `X-Ignition-API-Token`.

### Reusable Agent Skill (`ignition-git-studio`)

Point Claude Code, Codex, Gemini/Antigravity, or any shell-capable agent to [`.agents/skills/ignition-git-studio/SKILL.md`](./.agents/skills/ignition-git-studio/SKILL.md). It supports remote worktree editing with MCP tools or the bundled zero-dependency CLI helper [`.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs`](./.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs) (optional `IGNITION_WORKTREES_HOST_DIR` mapping for Docker bind-mounts).

### Key REST Endpoints (`/data/git-studio/api/*`)

| Method & Path | Purpose |
|---|---|
| `GET /agent/manifest` | Discover module version (`0.4.0`), active `repoIds`, auth header, worktrees base dir, and endpoints |
| `GET /agent/worktrees?repoId=...` | List linked worktrees with agent metadata, `aheadOfBase`, changed Ignition resources vs live, and `hasConflictsWithLive` |
| `POST /agent/worktree/claim` | Claim an isolated branch (`agent/<name>/<slug>`) & linked worktree |
| `GET /agent/worktree/files` | List non-sensitive files inside a claimed worktree (`prefix?`) |
| `GET /agent/worktree/file` | Read one UTF-8 file inside a claimed worktree (512 KiB cap) |
| `POST /agent/worktree/file` | Atomically write a UTF-8 file (strict JSON validation unless `allowInvalidJson=true`) |
| `POST /agent/worktree/delete-file` | Delete a non-sensitive file inside a claimed worktree |
| `POST /agent/worktree/commit` | Commit isolated changes inside the worktree (`markReady?`) without affecting live `main` |
| `POST /agent/worktree/status` | Update status (`WORKING`, `READY`, `MERGED`, `ABANDONED`) and optional note |
| `POST /agent/worktree/promote` | Apply worktree to live (`mode: "merge" \| "import" \| "switch"`, optional `cleanup`), enforce RBAC/safety guards, and rescan |
| `POST /commit/restore-file` | Restore a single file from a historical commit and rescan |
| `GET /diff/semantic` | Ignition-aware semantic diff for Perspective views, hierarchical tags/UDTs, manifests, and 8.3 JSON config |
| `GET /conflicts` · `POST /conflicts/resolve` · `POST /conflicts/complete` · `POST /conflicts/abort` | Full visual merge conflict lifecycle with `INVALID_JSON` checks |
| `GET /ssh/keys` · `POST /ssh/generate` · `POST /ssh/import` · `POST /ssh/delete` | Encrypted Ed25519 SSH key management |
| `GET /pr/link` | Generate provider compare/PR/MR URL for GitHub, GitLab, Bitbucket, Azure DevOps, or Gitea |

### Zero-Dependency MCP Server (`tools/git-studio-mcp.mjs` v0.4.0)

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

**14 tools exposed:** `ignition_git_manifest`, `ignition_git_repos`, `ignition_git_claim_worktree`, `ignition_git_list_worktrees`, `ignition_git_list_worktree_files`, `ignition_git_read_worktree_file`, `ignition_git_write_worktree_file`, `ignition_git_delete_worktree_file`, `ignition_git_commit_worktree`, `ignition_git_set_worktree_status`, `ignition_git_diff_worktree`, `ignition_git_semantic_diff`, `ignition_git_conflicts`, `ignition_git_promote_worktree`.

---

## Architecture

```text
ignition-git-studio/
├── common/    (DG scope)  DTOs (v0.1–v0.4), @RpcInterface, CommitGraphLayoutEngine, IgnitionResourceClassifier, SemanticIgnitionDiff
├── gateway/   (G scope)   HybridGitEngine (Native CLI + JGit 7.1 + Apache SSHD), PureJavaWorktreeManager, WorktreeFiles,
│                          MergeConflicts, PullRequestLinks, CredentialStore (SystemEncryptionService), IgnitionSafetyGuard,
│                          GitStudioService (Audit + RBAC), REST & RPC
├── web-ui/    (G scope)   React 18 TypeScript SystemJS UMD bundle (mounted/gitStudio.js, #21272a dark, custom Select, SVG graph)
│                          + standalone interactive preview
├── designer/  (D scope)   DOCK_SIDE_WEST responsive sidebar & 3-pane workbench, GitStatusBarWidget, DesignerProjectReloader,
│                          AgentWorktreeReviewPanel (live pop-out sync), ConflictResolverPanel, SshKeysPanel, Semantic DiffViewerPanel
└── tools/                 git-studio-mcp.mjs (v0.4.0, zero-dependency Node stdio MCP server, 14 tools)
```

---

## Building, Testing & Signing

```bash
# Run all unit tests (:common 11, :gateway 32, :designer 77), build React WebUI bundle, and package .modl
./gradlew clean test build

# Run MCP & CLI smoke tests (3 tests)
node --test tools/git-studio-clients.test.mjs
```

Output module: `build/IgnitionGitStudio.unsigned.modl` (`version 0.4.0`, bundles `org.eclipse.jgit-7.1.0`, `org.eclipse.jgit.ssh.apache-7.1.0`, `sshd-osgi-2.14.0`, `sshd-sftp-2.14.0`, `eddsa-0.3.0`, `java-diff-utils-4.18`, `JavaEWAH-1.2.3` without `slf4j-api`/`gson`/`bouncycastle` conflicts).

Sign for production distribution:

```bash
./gradlew clean test build -PsignModl=true \
  -Pignition.signing.keystoreFile=/path/to/keystore.jks \
  -Pignition.signing.keystorePassword=... \
  -Pignition.signing.certFile=/path/to/cert.p7b \
  -Pignition.signing.certAlias=... \
  -Pignition.signing.certPassword=...
```

### Standalone WebUI Preview (No Gateway Required)

```bash
cd web-ui && npm install && npm run build:standalone
# Open web-ui/dist-standalone/index.html
```

---

## Installation & Safety Properties

1. Install the `.modl` via **Platform → System → Modules** (for unsigned dev builds, launch Ignition with `-Dignition.allowunsignedmodules=true`).
2. Open **Platform → Git Studio** in the Gateway, or use the bottom **StatusBar pill** / **View → Panels → Git Studio** inside the Designer.
3. Optional JVM system properties in `ignition.conf`:
   - `-Dgitstudio.protectedMode=true` — force protected read-safe mode.
   - `-Dgitstudio.protectedModes=prod,production` — deployment modes that block live tree mutations.
   - `-Dgitstudio.promoteActors=Ada,Bob` — case-insensitive allowlist for live promotion, merge, checkout, conflict completion/abort, file restore, discard, and pull (`403 RBAC_DENIED` otherwise).
   - `-Dgitstudio.blockApiTokenPromote=true` — block API-token callers from promoting to live so a human session is required.

---

## License

See [LICENSE](./LICENSE).
