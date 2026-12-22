# Ignition Git Studio v0.4.0 — MCP, REST API & Ignition 8.3 Reference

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

### The 14 MCP Tools (`git-studio-mcp.mjs` v0.4.0)

| Tool | Method & Route | Parameters (`*` required) |
|---|---|---|
| `ignition_git_manifest` | `GET /agent/manifest` | *(none)* |
| `ignition_git_repos` | `GET /overview` | *(none)* |
| `ignition_git_claim_worktree` | `POST /agent/worktree/claim` | `agentName*`, `task*`, `repoId`, `name`, `branch`, `baseRef` |
| `ignition_git_list_worktrees` | `GET /agent/worktrees` | `repoId` |
| `ignition_git_list_worktree_files` | `GET /agent/worktree/files` | `worktreePath*`, `repoId`, `prefix` |
| `ignition_git_read_worktree_file` | `GET /agent/worktree/file` | `worktreePath*`, `path*`, `repoId` |
| `ignition_git_write_worktree_file` | `POST /agent/worktree/file` | `worktreePath*`, `path*`, `content*`, `repoId`, `allowInvalidJson` |
| `ignition_git_delete_worktree_file` | `POST /agent/worktree/delete-file` | `worktreePath*`, `path*`, `repoId` |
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
| `GET /agent/worktree/files` | `repoId, worktreePath, prefix?` | Sorted entries with `path, sizeBytes, category, binary` |
| `GET /agent/worktree/file` | `repoId, worktreePath, path` | `worktreePath, path, content, exists, binary, sizeBytes` |
| `POST /agent/worktree/file` | `{ repoId, worktreePath, path, content, allowInvalidJson? }` | Create parent directories and replace the whole file |
| `POST /agent/worktree/delete-file` | `{ repoId, worktreePath, path }` | Delete one file if present |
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

## 3. Remote editing without Docker bind-mounts

Use the four file tools above or the bundled CLI. Set `WT` to the absolute Gateway path from
the claim and `IGNITION_DEFAULT_REPO` to the same repository.

```bash
cli=/srv/factory/repos/ignition-git-studio/.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs
node "$cli" files --worktree "$WT" --prefix ignition/
node "$cli" read-file --worktree "$WT" --path ignition/script-python/demo/code.py
node "$cli" write-file --worktree "$WT" --path ignition/script-python/demo/code.py --file ./code.py
printf 'test\n' | node "$cli" write-file --worktree "$WT" --path scratch.txt --file -
node "$cli" write-file --worktree "$WT" --path scratch.txt --content 'done'
node "$cli" delete-file --worktree "$WT" --path scratch.txt
```

File paths are relative to the verified linked worktree. Sensitive files, reserved paths, and
symlinks are excluded. Reads and writes are capped at 512 KiB. Missing files return
`exists=false` and empty content. Binary files return `binary=true` and empty content.
Supply one complete UTF-8 replacement per write. JSON is validated by default, including
manual conflict resolutions. Use `allowInvalidJson=true` (CLI `--allow-invalid-json`) only
for intentional exceptions. Review the diff before committing.

Gateway administrators can set `-Dgitstudio.promoteActors=Ada,Bob` to restrict promotion,
merge, checkout, branch creation with checkout, merge completion and abort, file restore,
discard and pull. The allowlist is case-insensitive. Designer RPC identifies callers as
`designer`. Set `-Dgitstudio.blockApiTokenPromote=true` to require a human session for
promotion. Neither policy can be bypassed with `force`. Remote pushes require an explicit
`forceWithLease` to request that mode.

### Optional host path translation

For local filesystem access in Docker, optionally mount `data/git-worktrees` onto the host so agents can edit files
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

Standard action responses contain `{ ok, message, code, detail, rescanned, activeDesigners, blockedPaths }`.

| `code` | Meaning | What the agent must do |
|---|---|---|
| `OK` | Operation succeeded | Proceed; record `detail` (e.g. commit SHA) |
| `WARNING_SENSITIVE` | Sensitive or reserved paths (`blockedPaths`) | Stop. File operations cannot override this check. |
| `INVALID_JSON` | Invalid JSON syntax | Correct the content before retrying |
| `RBAC_DENIED` | Caller policy denied the operation (HTTP 403) | Leave the worktree for an authorized reviewer |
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
