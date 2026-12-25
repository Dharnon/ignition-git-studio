---
name: ignition-git-studio
description: >-
  Connect an AI coding agent to an Ignition 8.3 Gateway running Ignition Git Studio (v0.5.1)
  to edit Ignition projects, Perspective views, Python scripts, Named Queries, tags/UDTs, and
  project resources safely in parallel inside isolated, leased Git worktrees. Use whenever the
  user asks an agent to work on Ignition 8.3 resources, claim a Git Studio worktree, validate
  Ignition JSON, inspect semantic diffs, preview 3-way merges, or collaborate alongside other
  agents and Ignition Designer users.
---

# Ignition Git Studio — Agent Workflow Skill (v0.5.1)

Use this skill to collaborate safely in parallel with human engineers in **Ignition Designer** and
other AI agents against an **Ignition 8.3.11+** Gateway running **Ignition Git Studio v0.5.1**.

> **Security Requirement:** Run Ignition **8.3.11 or newer** (`CVE-2026-114938` / Java4Shell).
> The Gateway logs a startup warning if running an older 8.3 build.
>
> **First-time install or Production Gateway?** Follow
> [`ignition-git-studio-install`](../ignition-git-studio-install/SKILL.md) before connecting agents.

## Environment & Prerequisites

Required environment variables (ask the user if missing — never hardcode tokens):

- `IGNITION_URL` — Gateway base URL (default: `http://127.0.0.1:8088`)
- `IGNITION_API_TOKEN` — Ignition 8.3 API token (`X-Ignition-API-Token`, scoped strictly to `AGENT` role by default)
- `IGNITION_DEFAULT_REPO` — Explicit target repoId (e.g. `project:PlantSCADA`). Required if `--repo` / `repoId` is omitted.
- `IGNITION_WORKTREES_HOST_DIR` *(optional)* — Host path bind-mounted to `data/git-worktrees` in Docker.

## Authorization & Safety Model (v0.5.1)

- **Deny-by-default RBAC:** Every API/RPC action maps to `AGENT`, `REVIEWER`, `RELEASER`, or `ADMIN`.
- **API tokens default strictly to `AGENT`.** They can only access allowed project repos (`gateway-data` is hidden/blocked unless `-Dgitstudio.allowAgentGatewayData=true`), only see/edit worktrees they own, only edit allowed Ignition project resource paths, and cannot approve or promote commits.
- **No silent overrides:** Secret scanning (`SECRET_DETECTED`) and strict Ignition resource validation (`INVALID_JSON` / `VALIDATION_FAILED`) are enforced on every write, commit, approval, and promotion.
- **SHA-bound human approval & transactional promotion:** A human `REVIEWER`/`ADMIN` must run `approve` on a clean `READY` worktree before a human `RELEASER`/`ADMIN` promotes the exact approved SHA via `mode=merge` (with backup ref creation and automatic rollback on failure).

## Standard Parallel Workflow (Steps 1–6)

Replace `CLI` below with `node <skill-dir>/scripts/git-studio-cli.mjs` (or call the equivalent
`ignition_git_*` MCP tool).

### 1. Discover Repositories & Own Worktrees

```bash
CLI manifest
CLI repos
CLI list --repo project:PlantSCADA
```

Always pass explicit `--repo` (or set `IGNITION_DEFAULT_REPO`).

### 2. Claim Your Isolated, Leased Worktree

```bash
CLI claim --repo project:PlantSCADA --agent claude --task "Alarm Banner KPI redesign" \
  --reserved com.inductiveautomation.perspective/views/Alarms/AlarmBanner
```

Optional `--reserved` prevents sibling worktrees from reserving overlapping Ignition resources (`RESOURCE_RESERVED`).
Save `worktree.worktree.path`, `worktree.meta.leaseExpiresEpochSeconds`, and `worktree.worktree.branch`.

### 3. Edit Allowed Ignition Resources Inside Your Worktree Only

```bash
CLI files --repo project:PlantSCADA --worktree "$WT" --prefix ignition/script-python/ --offset 0 --limit 200
CLI read-file --repo project:PlantSCADA --worktree "$WT" --path ignition/script-python/demo/code.py
CLI write-file --repo project:PlantSCADA --worktree "$WT" --path ignition/script-python/demo/code.py \
  --file ./code.py --expected-sha "$HEAD_SHA"
CLI delete-file --repo project:PlantSCADA --worktree "$WT" --path ignition/script-python/demo/old.py \
  --expected-sha "$HEAD_SHA"
```

- Pass `--expected-sha` for optimistic concurrency (`409 STALE_REVISION` if HEAD moved).
- Renew long-running worktrees with `CLI renew-lease --repo project:PlantSCADA --worktree "$WT"`.
- Allowed paths include `project.json`, `tags.json`, `com.inductiveautomation.perspective/`,
  `com.inductiveautomation.vision/`, `ignition/script-python/`, `ignition/named-query/`,
  `ignition/global-props/`, and `ignition/webdev/`.

### 4. Validate, Preview Merge & Self-Review

```bash
CLI validate --repo project:PlantSCADA --worktree "$WT"
CLI merge-preview --repo project:PlantSCADA --worktree "$WT"
CLI semantic-diff --repo project:PlantSCADA --worktree "$WT" \
  --path "com.inductiveautomation.perspective/views/Alarms/AlarmBanner"
CLI diff --repo project:PlantSCADA --worktree "$WT" \
  --path "ignition/named-query/OEE/Summary"
```

#### Visual Preview Capture (Perspective Views, v0.5.1)

Render isolated before/after/diff PNGs with headless Chromium + zero-dependency `png-diff.mjs`
and attach them to the worktree for human review:

```bash
# Render changed Perspective views via sandbox container or host projects dir
node tools/git-studio-preview.mjs \
  --repo project:PlantSCADA --worktree "$WT" \
  --sandbox-url http://127.0.0.1:8088 \
  --sandbox-container ignition-sandbox \
  --viewports desktop,mobile \
  --note "AlarmBanner KPI redesign"

# Or via CLI helper:
CLI render-preview --repo project:PlantSCADA --worktree "$WT" --sandbox-projects-dir /path/to/data/projects
CLI previews --repo project:PlantSCADA --worktree "$WT"
```

Use `--dry-run --out-dir ./previews` to inspect PNGs locally without uploading.
Pass `--docker-image inductiveautomation/ignition:8.3.11` to spin up a disposable sandbox container
(always removed on exit).

### 5. Commit & Mark `READY`

```bash
CLI commit --repo project:PlantSCADA --worktree "$WT" \
  --message "Add KPI counter strip to AlarmBanner view" --ready --expected-sha "$HEAD_SHA"
```

If you edit or commit again later, any prior SHA approval is automatically invalidated.
Agents may only set status to `WORKING`, `READY`, or `ABANDONED` (never `MERGED`).

### 6. Human Approval & Promotion (Not Agent Actions)

Report `repoId`, `branch`, `worktreePath`, commit SHA, validation result, and `merge-preview`
summary to the engineer. A human reviewer/releaser completes:

```bash
# REVIEWER or ADMIN
CLI approve --repo project:PlantSCADA --worktree "$WT" --expected-sha "$COMMIT_SHA"

# RELEASER or ADMIN (creates backup ref, merges exact approved SHA, rolls back on failure)
CLI promote --repo project:PlantSCADA --worktree "$WT" --mode merge --expected-sha "$COMMIT_SHA"
```

## References

- CLI helper: [scripts/git-studio-cli.mjs](./scripts/git-studio-cli.mjs)
- MCP config, full REST table, RBAC matrix, action codes & SSH `known_hosts` guide:
  [references/api-and-mcp.md](./references/api-and-mcp.md)
