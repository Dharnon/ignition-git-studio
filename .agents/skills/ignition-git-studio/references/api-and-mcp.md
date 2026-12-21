# Ignition Git Studio v0.3.0 — MCP, REST API & Ignition 8.3 Reference

Detailed reference for the [`ignition-git-studio`](../SKILL.md) skill.

---

## 1. MCP Server Setup (Recommended for Multi-Agent Orchestrators)

Requires Node.js 22+ (zero `npm install`). Add to **Claude Code**, **Codex**, **Cursor**, or **T3 Code**:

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

### The 10 MCP Tools (`git-studio-mcp.mjs` v0.3.0)

| Tool | Method & Route | Parameters (`*` required) |
|---|---|---|
| `ignition_git_manifest` | `GET /agent/manifest` | *(none)* |
| `ignition_git_repos` | `GET /overview` | *(none)* |
| `ignition_git_claim_worktree` | `POST /agent/worktree/claim` | `agentName*`, `task*`, `repoId`, `name`, `branch`, `baseRef` |
| `ignition_git_list_worktrees` | `GET /agent/worktrees` | `repoId` |
| `ignition_git_commit_worktree` | `POST /agent/worktree/commit` | `worktreePath*`, `message*`, `repoId`, `authorName`, `authorEmail`, `markReady`, `forceSensitive`, `force` |
| `ignition_git_set_worktree_status` | `POST /agent/worktree/status` | `worktreePath*`, `status*` (`WORKING\|READY\|MERGED\|ABANDONED`), `repoId`, `note` |
| `ignition_git_diff_worktree` | `GET /diff` | `worktreePath*`, `path*`, `repoId` |
| `ignition_git_semantic_diff` | `GET /diff/semantic` | `path*`, `repoId`, `worktreePath`, `staged`, `commitSha` |
| `ignition_git_conflicts` | `GET /conflicts` | `repoId` |
| `ignition_git_promote_worktree` | `POST /agent/worktree/promote` | `worktreePath*`, `repoId`, `mode` (`merge\|import\|switch`), `cleanup`, `force`, `forceActiveDesigners` |

---

## 2. REST API Reference

Base URL: `${IGNITION_URL}/data/git-studio/api`
Auth header: `X-Ignition-API-Token: <token>` (`PermissionType.READ` for `GET`, `PermissionType.WRITE` for `POST`).

| Method & Path | Query / JSON Body | Notes |
|---|---|---|
| `GET /agent/manifest` | — | Returns `moduleVersion`, `apiBasePath`, `authHeader`, `worktreesBaseDir`, `repoIds`, `endpoints` |
| `GET /overview` | — | Gateway info, engine mode, connected Designers, and all repos (`gateway-data`, `project:<name>`) |
| `GET /agent/worktrees` | `repoId` | Linked worktrees + `meta`, `aheadOfBase`, `changedResources`, `hasConflictsWithLive` |
| `POST /agent/worktree/claim` | `{ repoId, agentName, task, name?, branch?, baseRef? }` | Creates branch `agent/<agent>/<slug>` & linked worktree |
| `POST /agent/worktree/status` | `{ repoId, worktreePath, status, note? }` | Status: `WORKING`, `READY`, `MERGED`, `ABANDONED` |
| `POST /agent/worktree/commit` | `{ repoId, worktreePath, message, authorName?, authorEmail?, markReady?, forceSensitive? }` | Stages & commits inside worktree only |
| `POST /agent/worktree/promote` | `{ repoId, worktreePath, mode?, cleanup?, force? }` | `merge` (default), `import`, or `switch` (detached HEAD); triggers Gateway rescan |
| `GET /diff` | `repoId, worktreePath?, path, staged?, sha?` | Line-level diff; folder paths auto-resolve payload before `resource.json` |
| `GET /diff/semantic` | `repoId, path, worktreePath?, staged?, commitSha?` | Structural diff for Perspective Views, Tags/UDTs, Project Manifests, 8.3 JSON config |
| `GET /conflicts` | `repoId` | Active merge conflict list with `oursContent`, `theirsContent`, `baseContent`, `mergedContent` |
| `GET /pr/link` | `repoId, branch, baseBranch?, remote?` | Compare/PR/MR URL for GitHub, GitLab, Bitbucket, Azure DevOps, Gitea |

### Quick `curl` Examples

```bash
export IGNITION_URL="http://127.0.0.1:8088"
export IGNITION_API_TOKEN="<token>"

# Discover initialized repos and worktreesBaseDir
curl -sS -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  "$IGNITION_URL/data/git-studio/api/agent/manifest"

# Claim an isolated worktree
curl -sS -X POST -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"repoId":"project:PlantSCADA","agentName":"claude","task":"Alarm Banner KPI"}' \
  "$IGNITION_URL/data/git-studio/api/agent/worktree/claim"

# Semantic diff on a Perspective View folder inside the worktree
curl -sS -G -H "X-Ignition-API-Token: $IGNITION_API_TOKEN" \
  --data-urlencode "repoId=project:PlantSCADA" \
  --data-urlencode "worktreePath=/usr/local/bin/ignition/data/git-worktrees/PlantSCADA/claude-alarm-banner-kpi" \
  --data-urlencode "path=com.inductiveautomation.perspective/views/Alarms/AlarmBanner" \
  "$IGNITION_URL/data/git-studio/api/diff/semantic"
```

---

## 3. Docker Bind-Mount Path Translation

When Ignition 8.3 runs in Docker, mount `data/git-worktrees` onto the host so agents can edit files
with normal filesystem tools:

```bash
docker run -d ... \
  -v /srv/ignition-dev/git-worktrees:/usr/local/bin/ignition/data/git-worktrees \
  inductiveautomation/ignition:8.3.6 -- -Dignition.allowunsignedmodules=true
```

Then export:

```bash
export IGNITION_WORKTREES_HOST_DIR="/srv/ignition-dev/git-worktrees"
```

The CLI helper (`scripts/git-studio-cli.mjs`) preserves the Gateway's canonical `worktree.path`
(e.g. `/usr/local/bin/ignition/data/git-worktrees/PlantSCADA/claude-alarm-banner-kpi`) and adds a
`hostPath` property (e.g. `/srv/ignition-dev/git-worktrees/PlantSCADA/claude-alarm-banner-kpi`):

- Edit files under **`hostPath`**.
- Always pass **`worktree.path`** to `--worktree`, MCP, or REST calls.

---

## 4. Action Response Codes

Every write endpoint returns `{ ok, message, code, detail, rescanned, activeDesigners, blockedPaths }`.

| `code` | Meaning | What the agent must do |
|---|---|---|
| `OK` | Operation succeeded | Proceed; record `detail` (e.g. commit SHA) |
| `WARNING_SENSITIVE` | Sensitive files detected (`blockedPaths`) | **Stop.** Remove secrets/credential files or ask the user before retrying with `--force-sensitive` |
| `WARNING_DESIGNERS_CONNECTED` | Active Designers listed in `activeDesigners` | **Stop.** Report connected sessions; only force if user explicitly approves |
| `PROTECTED_MODE` | Gateway running in protected mode (e.g. `prod`) | **Stop.** Cannot mutate live tree; leave worktree `READY` |
| `MERGE_CONFLICT` | Merge hit conflicts (`blockedPaths`) | **Stop.** Leave worktree intact and report conflicting paths for the visual Conflict Resolver |
| `ERROR` | Validation, Git, or I/O failure | Read `message`, inspect state with `list`/`conflicts`, do not blind-retry destructive actions |

---

## 5. Ignition 8.3 Project Resource Layout

Inside a project worktree (`project:<Name>`):

```text
<worktree>/
├── project.json                                                    # Project manifest
├── com.inductiveautomation.perspective/views/<Folder>/<View>/
│   ├── view.json                                                   # Component tree, props, bindings
│   └── resource.json                                               # Scope/version metadata
├── ignition/script-python/<pkg>/<module>/
│   ├── code.py                                                     # Jython script module
│   └── resource.json
├── ignition/named-query/<Folder>/<Query>/
│   ├── query.sql                                                   # SQL query text
│   └── resource.json
└── config/resources/core/...                                       # Gateway-data repo only
```

Keep `resource.json` valid whenever adding a new resource. For `diff/semantic` and `diff`, Git
Studio automatically prefers payload files (`view.json`, `config.json`, `tags.json`, `code.py`,
`query.sql`, `style.json`) over `resource.json`.

---

## 6. Copy-Paste Prompts for Parallel Agents

**Agent A (Perspective UI):**
> Use the `ignition-git-studio` skill against `project:PlantSCADA` with `agentName=claude`. Claim a
> worktree for `"Alarm Banner KPI redesign"`, inspect sibling worktrees, update only
> `Alarms/AlarmBanner/view.json` inside your worktree, verify with `semantic-diff`, commit with
> `READY`, and do NOT promote to live.

**Agent B (Named Query / Backend):**
> Use the `ignition-git-studio` skill against `project:PlantSCADA` with `agentName=codex`. Claim a
> worktree for `"OEE Named Query optimization"`, check sibling worktrees, update only
> `ignition/named-query/OEE/Summary/query.sql` inside your worktree, verify with `diff`, commit
> with `READY`, and do NOT promote to live.
