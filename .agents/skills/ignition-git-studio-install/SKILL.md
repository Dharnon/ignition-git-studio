---
name: ignition-git-studio-install
description: >-
  Safely install, upgrade, configure, initialize, verify, or roll back Ignition Git Studio (v0.5.1)
  on an Ignition 8.3 Gateway—including already-running Gateways, existing projects or Git
  repositories, shared staging servers, and Production environments. Use whenever the user asks an
  agent to install, set up, deploy, onboard, harden, or enable Ignition Git Studio, configure
  protectedMode or RBAC allowlists, or initialize Git tracking on an existing Ignition 8.3 project.
---

# Ignition Git Studio — Safe Installation & Onboarding Skill (v0.5.1)

Follow this runbook whenever installing or onboarding **Ignition Git Studio (`io.rungsmith.ignition.gitstudio`)**
on an Ignition 8.3 Gateway. Treat **already-running** and **Production** Gateways as high-risk
environments: inspect first, back up second, configure policy before exposing access, and never
restart or mutate a live Gateway without explicit human approval.

For day-to-day branch, worktree, diff, and commit operations **after** installation, switch to
[`ignition-git-studio`](../ignition-git-studio/SKILL.md).

---

## Step 0 — Classify the Target Environment (Hard Gate)

Before running any write command, uploading a `.modl`, editing `ignition.conf`, or initializing
Git, perform **read-only discovery** and confirm every item below:

- **Ignition version:**
  - `< 8.3.0` → **STOP.** Unsupported (`requiredIgnitionVersion` is `8.3.0`).
  - `8.3.0 – 8.3.10` → Warn about **CVE-2026-114938** (logged by `GitStudioGatewayHook` on startup)
    and recommend upgrading to **8.3.11+** before rolling out to shared or Production Gateways.
- **Host OS:**
  - **Windows + Production** → **STOP and require Windows Staging validation first.** Automated QA
    for `v0.5.1` has been verified on Linux/Docker; Windows Gateway QA (NTFS locking, path edges) is
    still pending.
- **Deployment topology:** bare-metal service, Docker container, Redundancy pair, or EAM-managed
  Agent/Controller.
- **Active Deployment Mode:** check Ignition 8.3's active mode (e.g. `dev`, `staging`, `prod`,
  `production`).
- **Existing projects & Git state:** list `data/projects/*`, check whether `data/.git`,
  `data/projects/<Name>/.git`, or custom `.gitignore` files already exist.
- **Active sessions:** check connected Ignition Designers and live Perspective/Vision client count.
- **Docker module env:** check whether `GATEWAY_MODULES_ENABLED` is set in Compose/container env.

Classify the Gateway into one tier:

| Tier | Criteria | Required Posture |
| --- | --- | --- |
| **Tier 1 — Disposable / Local Dev** | Fresh Docker container or empty local lab, no live plant | Standard quickstart; verify checksum and avoid restricting `GATEWAY_MODULES_ENABLED`. |
| **Tier 2 — Running Shared Dev / Staging** | Live projects, active Designers, shared team, or existing `.git` | Verified `.gwbk` backup, explicit RBAC allowlists, per-project repos, maintenance notice before restart. |
| **Tier 3 — Production / Live Plant Floor** | 24/7 SCADA, PLCs/OPC/alarms/historian, or `prod`/`production` mode | **Prefer not running AI worktrees on Production.** Require explicit change-window approval, verified `.gwbk` backup, `-Dgitstudio.protectedMode=true`, strict RBAC allowlists, and external CI/EAM promotion. |

---

## Non-Negotiable Guardrails for Running & Production Gateways

1. **Recommend Dev/Staging-first architecture.**
   AI agents and Git Studio worktrees belong on **Dev/Staging**. Promote approved releases to
   Production via EAM, CI/CD, or change-controlled deployment. If the user explicitly requires
   installing Git Studio on Production (for inspection/audit), enforce **read-only live mode**
   (`-Dgitstudio.protectedMode=true`).
2. **Never silently restart a live Gateway.**
   `ignition.conf` `-Dgitstudio.*` flags require a Gateway restart (dropping active Designer,
   Perspective, and OPC/alarm runtime connections). Schedule restarts inside an approved
   maintenance window with human sign-off.
3. **Never re-init an existing `.git` repository or clobber `.gitignore`.**
   Inspect `data/.git` and `data/projects/<Name>/.git` before any init. On running Gateways, prefer
   **per-project repos (`project:<Name>`)** over `gateway-data` (`data/`) so runtime `db/`,
   `config/secrets/`, `master.key`, `certificates/`, and `opcua/` stay untouched. Never pass
   `createGitignore=true` over a custom `.gitignore` without backing it up and merging differences.
4. **Never mutate live repos while Designers are connected.**
   Stop on `WARNING_DESIGNERS_CONNECTED`. Never pass `force=true` or `forceActiveDesigners=true`.
5. **Always set explicit RBAC allowlists on Tier 2 and Tier 3 Gateways.**
   **Critical `AccessPolicy.java` behavior:** when *no* `-Dgitstudio.*Roles` or `-Dgitstudio.*Actors`
   properties are configured, **every verified human Designer/WebUI session receives `ADMIN`**.
   Always define explicit `adminRoles`, `reviewerRoles`, and `releaserRoles` on shared/prod hosts.
6. **Never point the Visual Preview Runner sandbox (`--sandbox-url`) at Production.**
   `tools/git-studio-preview.mjs` creates temporary `igs-preview-before` / `igs-preview-after`
   projects and calls `/data/api/v1/scan/projects`. Always target an isolated sandbox Gateway or
   disposable `--docker` container.

---

## 6-Step Safe Installation Procedure

### 1. Pre-Flight Check & Mandatory Backup

- For **Tier 2 / Tier 3**, capture and verify a fresh Gateway backup (`.gwbk`) plus a copy of
  `ignition.conf` (and `docker-compose.yml` if containerized) **before** making any change.
- Confirm free disk space under `<data>/git-worktrees` (size ≈ number of parallel worktrees ×
  project directory size).
- Download `IgnitionGitStudio.modl` and `SHA256SUMS.txt` from
  [GitHub Releases v0.5.1](https://github.com/Dharnon/ignition-git-studio/releases/tag/v0.5.1) and
  verify integrity:

```bash
sha256sum -c SHA256SUMS.txt --ignore-missing
```

### 2. Configure `ignition.conf` Policy Flags (Before Exposing Access)

Copy the matching profile from
[references/production-hardening.md](./references/production-hardening.md#1-ignitionconf-policy-profiles):

- **Tier 3 (Production):** `Profile A — Production (Protected / Read-Only Live)`
  (`protectedMode=true`, strict RBAC allowlists, `requireIndependentReviewer=true`,
  `blockApiTokenPromote=true`, `allowApiTokenPrivileged=false`, `allowAgentGatewayData=false`,
  `allowLegacyPromoteModes=false`, network/SSRF restrictions).
- **Tier 2 (Shared Dev / Staging):** `Profile B — Shared Staging / Dev`
  (explicit RBAC allowlists, `agentAllowedRepos=project:<Name>`, lease & worktree limits).
- **Tier 1 (Local Docker Dev):** `Profile C — Local Disposable Docker Dev`.

Check existing `wrapper.java.additional.<N>=` entries first and use **unused consecutive indices**
(duplicate indices are silently ignored or break startup in Tanuki Wrapper).

### 3. Install the Signed `.modl`

The release `IgnitionGitStudio.modl` is signed with the RungSmith RSA-3072 code-signing certificate
(no `-Dignition.allowunsignedmodules=true` flag required):

- **Existing Gateway (preferred):** Upload `IgnitionGitStudio.modl` via
  **Platform → System → Modules → Install or Upgrade a Module** and trust
  **RungSmith Ignition Git Studio** once when prompted. (For regulated enterprises requiring a
  commercial CA certificate, build with `-PsignModl=true` as documented in
  `docs/reference.md#building-testing--code-signing`.)
- **Docker:** Mount read-only to
  `/usr/local/bin/ignition/user-lib/modules/IgnitionGitStudio.modl:ro`. **Do not** restrict
  `GATEWAY_MODULES_ENABLED` (e.g. `perspective,sfc`), or Ignition 8.3 disables third-party modules
  omitted from that list.
- Restart the Gateway **only** if `ignition.conf` changed **and** the maintenance window is
  approved.

### 4. Onboard Existing Projects & Repositories Safely

Follow the decision matrix in
[references/production-hardening.md](./references/production-hardening.md#2-onboarding-existing-projects--git-repositories):

- **Project already has `.git`:** Do **not** run `repo.init`. Verify `.gitignore` covers secrets,
  runtime databases, and `git-worktrees/`, then inspect `git status` read-only.
- **Project has NO `.git`:** Confirm zero active Designers with unsaved changes, target
  `project:<Name>` (not `gateway-data` on running plants), verify the `.gitignore` checklist, and
  initialize with an initial baseline commit. **Never** force past `WARNING_SENSITIVE` or
  `SECRET_DETECTED` — fix the `.gitignore` or remove the secret first.

### 5. Create Scoped API Token & Configure MCP / Agent Skill

- On **Tier 1 / Tier 2** (skip write tokens on Tier 3 Production unless strictly read-only audit is
  approved), create a dedicated Ignition 8.3 API Key under **Platform → Security → API Keys**.
  API tokens default strictly to the `AGENT` role (`blockApiTokenPromote=true`). On Ignition `8.3.11`, API tokens send `X-Ignition-API-Token: <name>:<key>` and require a custom Security Level (e.g. `Authenticated/GitStudioAgent` granted in Gateway `readPermissions`/`writePermissions`), since `ApiTokenManager` ignores `Authenticated/Roles/*` on API keys.
- Pin `-Dgitstudio.agentAllowedRepos=project:<Name>` so tokens cannot touch unrelated projects.
- Configure `tools/git-studio-mcp.mjs` (Node.js 22+, 0 deps, 18 hardened tools) with
  `IGNITION_URL`, `IGNITION_API_TOKEN`, and `IGNITION_DEFAULT_REPO` (never hardcode tokens in Git).
- For day-to-day agent edits after install, use the
  [`ignition-git-studio`](../ignition-git-studio/SKILL.md) skill.

### 6. Post-Install Read-Only Verification

1. **Wrapper log:** confirm `io.rungsmith.ignition.gitstudio` (`0.5.1`) started with zero errors;
   note any `CVE-2026-114938` version warning if below `8.3.11`.
2. **Gateway WebUI:** open `/app/platform/git-studio` — verify repos load cleanly and confirm the
   **Protected** state appears on Tier 3 Production.
3. **API & negative RBAC smoke tests** (read-only):

```bash
curl -fsS -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  "$IGNITION_URL/data/git-studio/api/agent/manifest"

curl -fsS -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  "$IGNITION_URL/data/git-studio/api/overview"

# Negative test: AGENT token MUST be denied promotion (expect HTTP 403 / RBAC_DENIED)
curl -sS -o /dev/null -w "%{http_code}\n" -X POST \
  -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"repoId":"project:PlantSCADA","worktreePath":"/nonexistent","mode":"merge"}' \
  "$IGNITION_URL/data/git-studio/api/agent/worktree/promote"
```

Confirm `gateway-data` is absent from `overview` for the `AGENT` token (unless explicitly opted in).
4. **Designer check:** open the **Git Studio** `DOCK_SIDE_WEST` panel in Designer and confirm it
   loads without prompting or forcing a project reload.

---

## Rollback & Safe Uninstall

Removing Git Studio never deletes live `data/projects/` files. See the exact non-destructive
uninstall checklist in
[references/production-hardening.md](./references/production-hardening.md#rollback--safe-uninstall).

## References

- Production profiles, onboarding matrix, `.gitignore` checklist, SSH `known_hosts`, sandbox
  separation, Windows notes & rollback:
  [references/production-hardening.md](./references/production-hardening.md)
- Day-to-day agent workflow skill: [`../ignition-git-studio/SKILL.md`](../ignition-git-studio/SKILL.md)
- Full REST/MCP/security reference: [`../../../docs/reference.md`](../../../docs/reference.md)
