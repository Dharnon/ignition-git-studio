---
name: ignition-git-studio
description: >-
  Connect an AI coding agent to an Ignition 8.3 Gateway running Ignition Git Studio (v0.4.0)
  to edit Ignition projects, Perspective views, Python scripts, Named Queries, tags/UDTs, and
  Gateway configuration safely in parallel inside isolated Git worktrees. Use whenever the user
  asks an agent to work on Ignition 8.3 resources, claim a Git Studio worktree, inspect semantic
  diffs, check merge conflicts, or collaborate alongside other agents and Ignition Designer users.
---

# Ignition Git Studio — Agent Workflow Skill

Use this skill to collaborate safely in parallel with human engineers in **Ignition Designer** and
other AI agents (Claude, Codex, Gemini, T3 Code, Rungsmith) against an **Ignition 8.3** Gateway
running **Ignition Git Studio**.

## Environment & Prerequisites

Required environment variables (ask the user if missing — never hardcode tokens):

- `IGNITION_URL` — Gateway base URL (default: `http://127.0.0.1:8088`)
- `IGNITION_API_TOKEN` — Ignition 8.3 API token (`Platform → Security → API Keys`, `READ`/`WRITE`)
- `IGNITION_DEFAULT_REPO` *(optional)* — e.g. `project:PlantSCADA` or `gateway-data`
- `IGNITION_WORKTREES_HOST_DIR` *(optional)* — Host path bind-mounted to the Gateway's
  `data/git-worktrees` directory when Ignition runs in Docker (adds a `hostPath` field to `claim`
  and `list` output)

## Choose Your Connection Method

1. **MCP tools (preferred when available):** If `ignition_git_*` tools are available, call them
   directly. See [references/api-and-mcp.md](./references/api-and-mcp.md) for setup and schemas.
2. **Bundled zero-dependency CLI (works in any shell-capable agent, Node 22+):**
   Use [scripts/git-studio-cli.mjs](./scripts/git-studio-cli.mjs) — no `npm install` or MCP config needed.
3. **Direct REST API (fallback):** `GET`/`POST` under `${IGNITION_URL}/data/git-studio/api/*`
   with header `X-Ignition-API-Token`. See [references/api-and-mcp.md](./references/api-and-mcp.md).

## 5 Non-Negotiable Safety Rules

1. **Never edit live `data/projects/...` or `data/config/...` directly.** Always claim an isolated
   worktree first and edit only inside that worktree.
2. **Check sibling agents before editing.** Run `list` (`ignition_git_list_worktrees`) so parallel
   agents do not collide on the same Ignition resource.
3. **Use the canonical Gateway path** from `worktree.worktree.path` for every remote operation.
   The file API works without Docker bind-mounts. Use `hostPath` only for optional local file access.
4. **Respect safety blocks.** Remote editing excludes sensitive and reserved paths even with
   `force`. Stop on `RBAC_DENIED` or `PROTECTED_MODE`. Obtain explicit approval before overriding
   commit warnings or connected Designer checks. Fix `INVALID_JSON` before retrying.
5. **Do not promote to live unasked.** Leave your worktree committed with `markReady: true`
   (`READY`) so the engineer reviews the Semantic Diff in Ignition Designer and chooses
   **Apply & Merge to Live**, **Import Resources**, or **Push & PR**.

## Standard Parallel Workflow (Steps 1–6)

Replace `CLI` below with `node <skill-dir>/scripts/git-studio-cli.mjs` (or call the equivalent
`ignition_git_*` MCP tool).

### 1. Discover Repositories & Sibling Worktrees

```bash
CLI manifest
CLI repos
CLI list --repo project:PlantSCADA
```

Confirm your target `repoId` is initialized and note which resources other active (`WORKING` /
`READY`) agents are already modifying.

### 2. Claim Your Isolated Worktree

Use a distinct `--agent` name (`claude`, `codex`, `gemini`, etc.) and a short descriptive `--task`:

```bash
CLI claim --repo project:PlantSCADA --agent claude --task "Alarm Banner KPI redesign"
```

Save the following fields:
- `worktree.worktree.path` (canonical Gateway path for API/MCP calls)
- `worktree.hostPath` (local path to edit on the host when `IGNITION_WORKTREES_HOST_DIR` is set)
- `worktree.worktree.branch` (your isolated branch, e.g. `agent/claude/alarm-banner-kpi-redesign`)

### 3. Edit Ignition Resources Inside the Worktree Only

For a remote Gateway or Docker container, set `WT` to the canonical path from the claim and
`IGNITION_DEFAULT_REPO` to the claimed repository. No host filesystem access is required.

```bash
CLI files --worktree "$WT" --prefix ignition/script-python/
CLI read-file --worktree "$WT" --path ignition/script-python/demo/code.py
CLI write-file --worktree "$WT" --path ignition/script-python/demo/code.py --file ./code.py
CLI write-file --worktree "$WT" --path notes.txt --content 'Review pending'
printf 'Review complete\n' | CLI write-file --worktree "$WT" --path notes.txt --file -
CLI delete-file --worktree "$WT" --path notes.txt
```

Check `exists` and `binary` before replacing a file. Remote reads and writes are limited to
512 KiB per file. Supply the entire UTF-8 replacement, preserving whitespace. Use relative
paths inside the claimed worktree. Common project paths include

- Perspective Views: `com.inductiveautomation.perspective/views/<Path>/view.json` (+ `resource.json`)
- Script Libraries: `ignition/script-python/<pkg>/code.py` (+ `resource.json`)
- Named Queries: `ignition/named-query/<Path>/query.sql` (+ `resource.json`)
- Tags/UDTs & 8.3 JSON config: preserve valid JSON structure and `resource.json` metadata when
  adding new resources (layout details in [references/api-and-mcp.md](./references/api-and-mcp.md)).

### 4. Self-Review With Semantic Diff & Text Diff

Inspect every changed resource before committing:

```bash
# Structural diff for Perspective views, tags/UDTs, manifests, and 8.3 JSON config
CLI semantic-diff --repo project:PlantSCADA --worktree "<GATEWAY_WORKTREE_PATH>" \
  --path "com.inductiveautomation.perspective/views/Alarms/AlarmBanner"

# Line diff for Python scripts, SQL queries, or raw files
CLI diff --repo project:PlantSCADA --worktree "<GATEWAY_WORKTREE_PATH>" \
  --path "ignition/named-query/OEE/Summary"
```

Verify only intended files changed and no credentials/secrets were introduced.

### 5. Commit & Mark `READY`

```bash
CLI commit --repo project:PlantSCADA --worktree "<GATEWAY_WORKTREE_PATH>" \
  --message "Add KPI counter strip to AlarmBanner view" --ready
```

If you need to leave extra context for the reviewer without creating another commit:

```bash
CLI status --repo project:PlantSCADA --worktree "<GATEWAY_WORKTREE_PATH>" \
  --state READY --note "Updated AlarmBanner height 44->56 and added ia.display.kpi"
```

### 6. Report Back Concisely

Share with the user:
- `repoId`, `branch`, `worktreePath` (and `hostPath` if mapped)
- Commit SHA returned in `detail`
- Summary of semantic/line changes verified in step 4
- Confirmation that the worktree is `READY` for review in Designer's **Git Studio** sidebar or
  bottom **StatusBar** pill (and mention `conflicts` if any overlap was detected).

## Rework & Merge Conflicts

- **Follow-up changes:** Keep working on the **same** claimed worktree and run `commit --ready`
  again instead of claiming a duplicate worktree.
- **Checking conflicts:** Run `CLI conflicts --repo project:PlantSCADA` before switching or
  reporting completion if a sibling worktree changed the same resource.
- **Optional PR link (only if asked):** `CLI pr-link --repo project:PlantSCADA --branch "<branch>"`.
- **Promotion (only on explicit user instruction):**
  `CLI promote --repo project:PlantSCADA --worktree "<GATEWAY_WORKTREE_PATH>" --mode merge`.

## References

- CLI helper: [scripts/git-studio-cli.mjs](./scripts/git-studio-cli.mjs)
- MCP config, full REST table, action codes, Ignition 8.3 layout & parallel prompt templates:
  [references/api-and-mcp.md](./references/api-and-mcp.md)
