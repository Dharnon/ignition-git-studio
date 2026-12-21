# Ignition Git Studio (v0.3.0)

**VS Code / T3 Code–style Git workbench for Ignition 8.3** — built for **both human engineers in the Designer** and **parallel AI coding agents** (Claude, Codex, Gemini, Rungsmith, T3 Code) using isolated Git Worktrees.

Runs cleanly inside **Ignition 8.3.0+** (verified end-to-end on real **Ignition 8.3.6 Docker** with **zero `git` CLI installed** and on the **real graphical Ignition 8.3.6 Designer**). Free and Maker Edition compatible (`io.rungsmith.ignition.gitstudio`).

---

## Highlights in v0.3.0

- **VS Code Left Sidebar & Responsive Designer Workbench (`DOCK_SIDE_WEST`)**
  - Docks natively on the left side of the Ignition Designer (compact sidebar below `760px`, full 3-pane workbench at `760px+` or popped out via **Expand**).
  - Collapsible **Agent Worktrees**, **Changes** (inline Quick Commit `Ctrl+Enter`), **Branches** (1-click **Switch**), and **Commits** (multi-lane curved graph) right next to your Perspective views.
  - **Bottom StatusBar Quick-Switcher** (`main · ✓ clean · ● 1 agent ready`) mounted in the Designer footer — switch branches, jump into an agent worktree, quick commit, or open Git Studio in one click.
  - **Automatic Designer Project Reload:** `DesignerProjectReloader` checks for unsaved local edits and calls `IgnitionDesigner.updateProject()` when clean (or shows a **Reload Designer Project** banner when dirty).
  - Proper `WellKnownMenuConstants.VIEW_MENU_LOCATION` / `TOOLS_MENU_LOCATION` placement (no duplicate menus).
- **Seamless Ignition 8.3.6 Gateway Dark Theme**
  - Gateway React WebUI dark palette matches Ignition 8.3.6's native Platform sidebar (`#21272a`) and active blue (`#308cda`) so Git Studio blends seamlessly with no color seam.
- **Semantic Ignition Diff (`Semantic | Split | Unified`)**
  - Understands Perspective Views (`view.json` component hierarchy, props, custom properties, expression/tag bindings), Tags/UDTs, Project Manifests, and Ignition 8.3 JSON config resources (`SemanticIgnitionDiff`).
  - Automatically prefers payload files (`view.json`, `config.json`, `tags.json`, `code.py`, `query.sql`, `style.json`) over `resource.json` metadata when diffing worktree resource folders.
- **Visual Merge Conflict Resolver**
  - Dedicated 3-pane conflict resolver (**Ours** / **Theirs** / editable **Result** with marker highlighting) across Gateway WebUI and Designer.
  - Actions: **Accept Ours**, **Accept Theirs**, **Save Manual**, **Complete Merge**, and **Abort Merge**.
  - Automatic sidebar red alert banner and auto-open whenever a merge or `agent.promote` returns `MERGE_CONFLICT`.
- **SSH Authentication (Ed25519)**
  - Generate or import Ed25519 SSH keys directly in **Sync & Remotes → SSH Keys**; private keys are encrypted via Ignition's `SystemEncryptionService` (never returned to the browser).
  - Works on both **JGit 7.1** (via bundled Apache SSHD: `org.eclipse.jgit.ssh.apache`, `sshd-osgi`, `sshd-sftp`, `eddsa`) and **Native Git CLI** (`GIT_SSH_COMMAND`).
- **Push & PR Compare Links**
  - One-click **Push & PR** from Agent Worktree Review for **GitHub**, **GitLab**, **Bitbucket**, **Azure DevOps**, and **Gitea** (both HTTPS and SSH remotes).
- **First-Class Git Worktrees & Ignition 8.3 Safety**
  - Pure-Java `gitrepository-layout(5)` linked worktrees (`PureJavaWorktreeManager`) compatible with native `git worktree`, plus automatic fallback to native `git` CLI when present.
  - Sensitive-file staging guard (also enforced inside agent worktrees), connected-Designer confirmation modal, protected deployment modes (`-Dgitstudio.protectedModes=prod,production`), and live Gateway `requestScan()`.

---

## AI Agent Integration (Skill + REST + MCP Server v0.3.0)

Ignition 8.3's `PermissionType.READ` / `PermissionType.WRITE` supports **API Tokens** out of the box via header `X-Ignition-API-Token`.

### Reusable Agent Skill (`ignition-git-studio`)

Point Claude Code, Codex, Gemini/Antigravity, or any shell-capable agent to [`.agents/skills/ignition-git-studio/SKILL.md`](./.agents/skills/ignition-git-studio/SKILL.md). It guides agents through safe parallel worktree workflows using MCP tools when mounted, or the bundled zero-dependency CLI helper [`.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs`](./.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs) (with optional `IGNITION_WORKTREES_HOST_DIR` Docker path mapping and token redaction).

### Key v0.3 REST Endpoints (`/data/git-studio/api/*`)

| Method & Path | Purpose |
|---|---|
| `GET /agent/manifest` | Discover module version (`0.3.0`), active `repoIds`, auth header, worktrees base dir, and endpoints |
| `GET /agent/worktrees?repoId=...` | List linked worktrees with agent metadata, `aheadOfBase`, changed Ignition resources vs live, and `hasConflictsWithLive` |
| `POST /agent/worktree/claim` | Claim an isolated branch (`agent/<name>/<slug>`) & linked worktree |
| `POST /agent/worktree/commit` | Commit isolated changes inside the worktree (`markReady?`) without affecting live `main` |
| `POST /agent/worktree/status` | Update status (`WORKING`, `READY`, `MERGED`, `ABANDONED`) and optional note |
| `POST /agent/worktree/promote` | Apply worktree to live (`mode: "merge" \| "import" \| "switch"`, optional `cleanup`), enforce safety guards, and rescan |
| `POST /commit/restore-file` | Restore a single file from a historical commit and rescan |
| `GET /diff/semantic` | Ignition-aware semantic diff for Perspective views, tags/UDTs, manifests, and 8.3 JSON config |
| `GET /conflicts` · `POST /conflicts/resolve` · `POST /conflicts/complete` · `POST /conflicts/abort` | Full visual merge conflict lifecycle |
| `GET /ssh/keys` · `POST /ssh/generate` · `POST /ssh/import` · `POST /ssh/delete` | Encrypted Ed25519 SSH key management |
| `GET /pr/link` | Generate provider compare/PR/MR URL for GitHub, GitLab, Bitbucket, Azure DevOps, or Gitea |

### Zero-Dependency MCP Server (`tools/git-studio-mcp.mjs` v0.3.0)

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

**10 tools exposed:** `ignition_git_manifest`, `ignition_git_repos`, `ignition_git_claim_worktree`, `ignition_git_list_worktrees`, `ignition_git_commit_worktree`, `ignition_git_set_worktree_status`, `ignition_git_diff_worktree`, `ignition_git_semantic_diff`, `ignition_git_conflicts`, `ignition_git_promote_worktree`.

---

## Architecture

```text
ignition-git-studio/
├── common/    (DG scope)  DTOs (v0.1–v0.3), @RpcInterface, CommitGraphLayoutEngine, IgnitionResourceClassifier, SemanticIgnitionDiff
├── gateway/   (G scope)   HybridGitEngine (Native CLI + JGit 7.1 + Apache SSHD), PureJavaWorktreeManager, MergeConflicts,
│                          PullRequestLinks, CredentialStore (SystemEncryptionService), IgnitionSafetyGuard, GitStudioService, REST & RPC
├── web-ui/    (G scope)   React 18 TypeScript SystemJS UMD bundle (mounted/gitStudio.js, #21272a dark) + standalone interactive preview
├── designer/  (D scope)   DOCK_SIDE_WEST responsive sidebar & 3-pane workbench, GitStatusBarWidget, DesignerProjectReloader,
│                          AgentWorktreeReviewPanel, ConflictResolverPanel, SshKeysPanel, Semantic DiffViewerPanel & RSyntaxTextArea
└── tools/                 git-studio-mcp.mjs (v0.3.0, zero-dependency Node stdio MCP server)
```

---

## Building, Testing & Signing

```bash
# Run all unit tests (:common 8, :gateway 26, :designer 69), build React WebUI bundle, and package .modl
./gradlew clean test build
```

Output module: `build/IgnitionGitStudio.unsigned.modl` (`version 0.3.0`, bundles `org.eclipse.jgit-7.1.0`, `org.eclipse.jgit.ssh.apache-7.1.0`, `sshd-osgi-2.14.0`, `sshd-sftp-2.14.0`, `eddsa-0.3.0`, `java-diff-utils-4.18` without `slf4j-api`/`gson`/`bouncycastle` conflicts).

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

---

## License

See [LICENSE](./LICENSE).
