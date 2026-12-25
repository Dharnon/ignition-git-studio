# Production Hardening, Onboarding & Rollback Reference

Detailed configuration reference for [`ignition-git-studio-install`](../SKILL.md) (v0.5.1).

---

## 1. `ignition.conf` Policy Profiles

Before editing `data/ignition.conf`, **back it up** and list existing
`wrapper.java.additional.` lines so you assign **unused consecutive indices**. Duplicate indices
cause Tanuki Wrapper to ignore properties or fail startup.

> **Critical RBAC default (`AccessPolicy.java`):** API tokens (`X-Ignition-API-Token`) are strictly
> confined to `AGENT`. However, if **none** of `-Dgitstudio.*Roles` or `-Dgitstudio.*Actors` are
> configured, **every verified human Designer/WebUI session is granted `ADMIN`**. Always configure
> explicit allowlists on shared Staging and Production Gateways.

### Profile A — Production (Protected / Read-Only Live)

Use when Git Studio is installed on a Production Gateway solely for visibility, auditability, or
change-controlled inspection while development happens on Dev/Staging:

```properties
# Replace <N>.. with unused consecutive wrapper.java.additional indices
wrapper.java.additional.<N+0>=-Dgitstudio.protectedMode=true
wrapper.java.additional.<N+1>=-Dgitstudio.protectedModes=prod,production
wrapper.java.additional.<N+2>=-Dgitstudio.adminRoles=Administrator
wrapper.java.additional.<N+3>=-Dgitstudio.reviewerRoles=LeadEngineer,Administrator
wrapper.java.additional.<N+4>=-Dgitstudio.releaserRoles=ReleaseManager,Administrator
wrapper.java.additional.<N+5>=-Dgitstudio.requireIndependentReviewer=true
wrapper.java.additional.<N+6>=-Dgitstudio.blockApiTokenPromote=true
wrapper.java.additional.<N+7>=-Dgitstudio.allowApiTokenPrivileged=false
wrapper.java.additional.<N+8>=-Dgitstudio.allowAgentGatewayData=false
wrapper.java.additional.<N+9>=-Dgitstudio.allowLegacyPromoteModes=false
wrapper.java.additional.<N+10>=-Dgitstudio.allowedRemoteHosts=github.com,gitlab.com
wrapper.java.additional.<N+11>=-Dgitstudio.allowInsecureHttp=false
wrapper.java.additional.<N+12>=-Dgitstudio.allowLocalFileRemotes=false
wrapper.java.additional.<N+13>=-Dgitstudio.allowPrivateRemotes=false
```

Replace `Administrator`, `LeadEngineer`, `ReleaseManager`, and `allowedRemoteHosts` with your
Identity Provider's real role names and Git hostnames. Restart inside an approved maintenance window.

### Profile B — Shared Staging / Dev (Multi-Engineer + AI Agents)

Use on shared Dev or Staging Gateways where engineers and AI agents collaborate via isolated
worktrees and humans approve and merge exact SHAs:

```properties
# Replace <N>.. with unused consecutive wrapper.java.additional indices
wrapper.java.additional.<N+0>=-Dgitstudio.protectedModes=prod,production
wrapper.java.additional.<N+1>=-Dgitstudio.adminRoles=Administrator
wrapper.java.additional.<N+2>=-Dgitstudio.reviewerRoles=Engineer,LeadEngineer,Administrator
wrapper.java.additional.<N+3>=-Dgitstudio.releaserRoles=LeadEngineer,ReleaseManager,Administrator
wrapper.java.additional.<N+4>=-Dgitstudio.agentAllowedRepos=project:PlantSCADA
wrapper.java.additional.<N+5>=-Dgitstudio.requireIndependentReviewer=true
wrapper.java.additional.<N+6>=-Dgitstudio.blockApiTokenPromote=true
wrapper.java.additional.<N+7>=-Dgitstudio.allowApiTokenPrivileged=false
wrapper.java.additional.<N+8>=-Dgitstudio.allowAgentGatewayData=false
wrapper.java.additional.<N+9>=-Dgitstudio.allowLegacyPromoteModes=false
wrapper.java.additional.<N+10>=-Dgitstudio.worktreeLeaseSeconds=14400
wrapper.java.additional.<N+11>=-Dgitstudio.maxWorktreesPerRepo=16
wrapper.java.additional.<N+12>=-Dgitstudio.allowedRemoteHosts=github.com,gitlab.com
wrapper.java.additional.<N+13>=-Dgitstudio.allowInsecureHttp=false
wrapper.java.additional.<N+14>=-Dgitstudio.allowLocalFileRemotes=false
wrapper.java.additional.<N+15>=-Dgitstudio.allowPrivateRemotes=false
```

Optional: restrict individual usernames via `-Dgitstudio.adminActors`, `reviewerActors`,
`releaserActors`, or `agentActors` (comma-separated). Note: `promoteActors` is a legacy alias for
`releaserActors`.

### Profile C — Local Disposable Docker Dev (`8.3.11+`)

```yaml
services:
  ignition:
    image: inductiveautomation/ignition:8.3.11
    container_name: ignition-git-studio
    ports:
      - "9088:8088"
    environment:
      ACCEPT_IGNITION_EULA: "Y"
      GATEWAY_ADMIN_USERNAME: "admin"
      GATEWAY_ADMIN_PASSWORD: "${GATEWAY_ADMIN_PASSWORD:-change-me-now}"
      IGNITION_EDITION: "standard"
      # Do NOT restrict GATEWAY_MODULES_ENABLED when mounting third-party .modl files
      # directly into user-lib/modules/, or Ignition 8.3 will disable them.
    volumes:
      - ./modules/IgnitionGitStudio.modl:/usr/local/bin/ignition/user-lib/modules/IgnitionGitStudio.modl:ro
      - ./git-worktrees:/git-worktrees
```

No `-Dignition.allowunsignedmodules=true` flag is required with the signed v0.5.1 release `.modl`.
Trust **RungSmith Ignition Git Studio** once under **Platform → System → Modules**.

---

## 2. Onboarding Existing Projects & Git Repositories

| Current State | Recommended Action | What to Avoid |
| --- | --- | --- |
| **No `.git` anywhere (running Gateway)** | Take a `.gwbk` backup, confirm zero Designers have unsaved edits, inspect/create `.gitignore` inside `data/projects/<Name>/`, then initialize **`project:<Name>`** with an initial baseline commit. | Do **not** start by initializing `gateway-data` (`data/`) on a live plant Gateway, and do **not** bypass `WARNING_SENSITIVE` or `SECRET_DETECTED`. |
| **Existing `.git` inside `data/projects/<Name>/`** | Leave `.git` untouched. Do **not** call `repo.init`. Verify `.gitignore` covers secrets/caches/`git-worktrees/` and verify clean `git status` before opening in Git Studio. | Do **not** pass `createGitignore=true` (overwrites existing `.gitignore`). |
| **Existing monorepo `.git` at `data/`** | Leave `.git` untouched. Verify `git-worktrees/` and all sensitive paths below are ignored. Keep `allowAgentGatewayData=false` unless explicitly reviewed. | Do **not** initialize nested `.git` repos inside `data/projects/*` without explicit monorepo migration approval. |
| **Redundancy pair or EAM-managed Gateway** | Install Git Studio on the **Dev/Staging** Gateway (or EAM Controller) and keep Production read-only (`protectedMode=true`). Let EAM/backup sync manage Production failover. | Do **not** run concurrent Git worktree writes against a live redundant Backup node or bypass EAM promotion workflows. |

### Required `.gitignore` Safety Checklist

Ensure every tracked repository ignores Ignition runtime state, secrets, instance identity, and
linked worktrees (matches `IgnitionResourceClassifier.IGNITION_83_GITIGNORE_TEMPLATE` plus Git
Studio credential files written by `repo.init`):

- **Runtime & caches:** `logs/`, `*.log`, `*.bak`, `*.tmp`, `.context.tmp`, `jar-cache/`,
  `metricsdb/`, `temp/`, `cache/`, `**/.resources/`
- **Databases & local state:** `db/`, `db-backups/`, `*.idb`, `*.sqlite`, `*.s3db`, `local.db`
- **Gateway instance, secrets & certs (NEVER commit):** `ignition.conf`, `gateway.xml`,
  `gateway.xml_clean`, `.gateway.xml.bak`, `redundancy.xml`, `.redundancy.xml.bak`,
  `init.properties.bak`, `commissioning.json`, `modules.json`, `*.env`, `config/secrets/`,
  `**/master.key`, `config/resources/local/`, `certificates/`, `keystore/`, `opcua/`, `*.cer`,
  `*.pem`, `*.p12`, `*.jks`
- **Git Studio state & OS noise:** `git-worktrees/`, `git-studio-credentials*`, `git-studio-ssh*`,
  `known_hosts`, `.DS_Store`, `Thumbs.db`

---

## 3. SSH `known_hosts` Pinning & Remote Security

- Git Studio enforces **`StrictHostKeyChecking=yes`** for SSH remotes.
- Manage trusted host keys exclusively with an **`ADMIN`** human session via:
  - `GET /data/git-studio/api/ssh/known-hosts`
  - `POST /data/git-studio/api/ssh/known-hosts/add`
  - `POST /data/git-studio/api/ssh/known-hosts/remove`
- Keep `-Dgitstudio.allowInsecureHttp=false`, `-Dgitstudio.allowLocalFileRemotes=false`, and
  `-Dgitstudio.allowPrivateRemotes=false` enabled unless you intentionally operate an air-gapped
  internal Git server (prefer pinning exact hostnames via `-Dgitstudio.allowedRemoteHosts=...`).

---

## 4. Visual Perspective Preview Sandbox Separation

`tools/git-studio-preview.mjs` imports temporary projects (`igs-preview-before` and
`igs-preview-after`) and triggers `/data/api/v1/scan/projects` on `--sandbox-url`.

- **NEVER** pass a Production Gateway URL to `--sandbox-url`.
- Always point `--url` at your Dev/Staging Git Studio Gateway and `--sandbox-url` at a separate
  disposable Ignition sandbox (or use `--docker --docker-image inductiveautomation/ignition:8.3.11`,
  which auto-removes the container on exit).
- Note that `git-studio-preview.mjs` checks `--chrome`, `$PLAYWRIGHT_BROWSERS_PATH`,
  `~/.cache/ms-playwright`, and `PATH` (`google-chrome`, `chromium`, `chromium-browser`).

---

## 5. Windows vs. Linux Notes

- **Linux / Docker (`8.3.6` & `8.3.11` E2E verified; `8.3.11+` recommended):** Primary tested environment for
  `v0.5.1` (signed `.modl` loading, pure-Java JGit worktrees with no `git` CLI, concurrent
  multi-agent MCP runs, API/RBAC/audit, headless Perspective rendering, Designer Swing snapshots).
- **Windows Gateways (QA pending):** Before deploying to a Windows Production host, validate on a
  Windows **Staging** Gateway covering:
  - NTFS file locking during live project scans, checkouts, and merges with Designers open.
  - Long path limits and forward/backslash path normalization in `<data>\git-worktrees`.
  - Windows Service restart behavior and Tanuki `ignition.conf` `wrapper.java.additional.<N>`
    numbering.

---

## Rollback & Safe Uninstall

Uninstalling Ignition Git Studio does **not** delete or alter live files under `data/projects/` or
`data/config/`.

1. In the Gateway WebUI, open **Platform → System → Modules**, locate **Ignition Git Studio**
   (`io.rungsmith.ignition.gitstudio`), and click **Uninstall** (or remove the mounted `.modl` from
   `user-lib/modules/` in Docker).
2. Remove the `wrapper.java.additional.<N>=-Dgitstudio.*` lines you added to `data/ignition.conf`
   (or restore your pre-install `ignition.conf` backup).
3. Restart the Gateway inside a maintenance window if you modified `ignition.conf`.
4. Confirm Ignition is healthy, projects still load, and **only optionally** clean up:
   - `<data>/git-worktrees/` (if no unmerged agent branches remain).
   - Revoke any `AGENT` API keys created under **Platform → Security → API Keys**.
   - Leave or delete `.git` / `.gitignore` inside `data/projects/<Name>/` as desired (preserving
     `.git` keeps full history intact without the module).
5. If a serious runtime issue occurs during maintenance, restore the verified pre-install `.gwbk`
   backup.
