#!/usr/bin/env node
/**
 * Zero-dependency CLI helper for Ignition Git Studio (v0.4.0).
 * Requires Node.js 22+. Works with any shell-capable AI agent without MCP setup.
 */
import path from 'node:path';
import { readFileSync } from 'node:fs';
import { parseArgs } from 'node:util';

const rawBase = (process.env.IGNITION_URL || 'http://127.0.0.1:8088').replace(/\/+$/, '');
const apiBase = `${rawBase}/data/git-studio/api/`;
const token = process.env.IGNITION_API_TOKEN || '';
const defaultRepo = process.env.IGNITION_DEFAULT_REPO || '';
const hostWorktreesDir = process.env.IGNITION_WORKTREES_HOST_DIR || '';

const HELP = `Ignition Git Studio CLI (zero-dependency, Node 22+)

Environment:
  IGNITION_URL                 Gateway base URL (default: http://127.0.0.1:8088)
  IGNITION_API_TOKEN           Ignition 8.3 API token (X-Ignition-API-Token)
  IGNITION_DEFAULT_REPO        Default repoId (e.g. project:PlantSCADA)
  IGNITION_WORKTREES_HOST_DIR  Host directory bind-mounted to data/git-worktrees
                               (adds hostPath to claim/list output)

Usage:
  git-studio-cli.mjs <command> [options]

Commands:
  manifest
      Discover module version, repoIds, worktreesBaseDir, and agent routes.
  repos
      List Gateway and project repositories with live Git status.
  list [--repo <id>]
      List linked worktrees, agent metadata, changed resources, and conflicts.
  claim --agent <name> --task <task> [--repo <id>] [--branch <b>] [--name <n>] [--base <ref>]
      Claim an isolated branch and linked worktree.
  files --worktree <path> [--prefix <rel>] [--repo <id>]
      List files remotely without mounting the Gateway filesystem.
  read-file --worktree <path> --path <rel> [--repo <id>]
      Return UTF-8 content and metadata (512 KiB maximum).
  write-file --worktree <path> --path <rel> (--content <text> | --file <localPath|->)
             [--allow-invalid-json] [--repo <id>]
      Write UTF-8 text atomically. Use --file - to read stdin.
  delete-file --worktree <path> --path <rel> [--repo <id>]
      Delete one file in the linked worktree.
  status --worktree <path> --state <WORKING|READY|MERGED|ABANDONED> [--note <text>] [--repo <id>]
      Update worktree status and optional review note.
  commit --worktree <path> --message <msg> [--ready] [--author-name <n>] [--author-email <e>]
         [--force-sensitive] [--repo <id>]
      Commit all changes in a linked worktree (optionally marking READY).
  diff --worktree <path> --path <rel> [--repo <id>]
      Line diff comparing live vs linked worktree for a file or resource folder.
  semantic-diff --path <rel> [--worktree <path>] [--staged] [--sha <sha>] [--repo <id>]
      Semantic Ignition diff for Perspective views, tags/UDTs, manifests, and JSON config.
  conflicts [--repo <id>]
      List unresolved merge conflicts with ours/theirs/base/working content.
  pr-link --branch <b> [--base <base>] [--remote <r>] [--repo <id>]
      Generate a PR/MR compare URL for the configured remote.
  promote --worktree <path> [--mode merge|import|switch] [--cleanup] [--force] [--repo <id>]
      Promote a worktree to live and rescan (only when explicitly approved by user).
`;

function redact(value) {
  return JSON.stringify(
    value,
    (_, v) => (token && typeof v === 'string' ? v.replaceAll(token, '[redacted]') : v),
    2,
  );
}

function writeOut(value) {
  process.stdout.write(redact(value) + '\n');
}

function fail(message, code = 1) {
  const safe = token ? message.replaceAll(token, '[redacted]') : message;
  process.stderr.write(safe + '\n');
  process.exit(code);
}

function cleanParams(obj) {
  const out = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined && v !== null && (v !== '' || k === 'content')) out[k] = v;
  }
  return out;
}

async function apiRequest(method, relPath, params = {}) {
  const cleaned = cleanParams(params);
  const url = new URL(relPath, apiBase);
  const headers = { Accept: 'application/json' };
  if (token) headers['X-Ignition-API-Token'] = token;

  const init = {
    method,
    headers,
    redirect: 'error',
    signal: AbortSignal.timeout(90000),
  };

  if (method === 'GET') {
    for (const [k, v] of Object.entries(cleaned)) {
      url.searchParams.set(k, String(v));
    }
  } else {
    headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(cleaned);
  }

  let response;
  try {
    response = await fetch(url, init);
  } catch (err) {
    fail(`Gateway request failed (${url.pathname}): ${err?.message || err}`);
  }

  const text = await response.text();
  let data;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    fail(`Expected JSON from Gateway (HTTP ${response.status}): ${text.slice(0, 300)}`);
  }

  return { ok: response.ok, status: response.status, data };
}

function computeHostPath(gatewayPath, worktreesBaseDir) {
  if (!hostWorktreesDir || !gatewayPath || typeof gatewayPath !== 'string') return undefined;
  const normGateway = gatewayPath.replace(/\\/g, '/');
  let rel = null;
  if (worktreesBaseDir && typeof worktreesBaseDir === 'string') {
    const normBase = worktreesBaseDir.replace(/\\/g, '/').replace(/\/+$/, '') + '/';
    if (normGateway.startsWith(normBase)) {
      rel = normGateway.slice(normBase.length);
    }
  }
  if (rel === null) {
    const marker = '/git-worktrees/';
    const idx = normGateway.indexOf(marker);
    if (idx !== -1) rel = normGateway.slice(idx + marker.length);
  }
  if (rel === null) return undefined;
  return path.join(hostWorktreesDir, ...rel.split('/').filter(Boolean));
}

async function resolveWorktreesBaseDir() {
  if (!hostWorktreesDir) return null;
  try {
    const res = await apiRequest('GET', 'agent/manifest');
    if (res.ok && res.data?.worktreesBaseDir) return res.data.worktreesBaseDir;
  } catch {
    // Fall back to /git-worktrees/ marker detection in computeHostPath.
  }
  return null;
}

function enrichWorktreeEntry(entry, baseDir) {
  if (!hostWorktreesDir || !entry || typeof entry !== 'object') return entry;
  const gwPath = entry.worktree?.path;
  const hostPath = computeHostPath(gwPath, baseDir);
  return hostPath ? { ...entry, hostPath } : entry;
}

function requireOpt(values, key, flagName) {
  const v = values[key];
  if (typeof v !== 'string' || !v.trim()) {
    fail(`Missing required option ${flagName}. Run with --help for usage.`);
  }
  return v.trim();
}

function repoOpt(values) {
  const v = values.repo || defaultRepo;
  return v && v.trim() ? v.trim() : undefined;
}

async function main() {
  const argv = process.argv.slice(2);
  if (argv.length === 0 || argv[0] === '--help' || argv[0] === '-h' || argv[0] === 'help') {
    process.stdout.write(HELP);
    return;
  }

  const command = argv[0];
  let parsed;
  try {
    parsed = parseArgs({
      args: argv.slice(1),
      strict: true,
      allowPositionals: false,
      options: {
        help: { type: 'boolean', short: 'h' },
        repo: { type: 'string' },
        agent: { type: 'string' },
        task: { type: 'string' },
        name: { type: 'string' },
        branch: { type: 'string' },
        base: { type: 'string' },
        remote: { type: 'string' },
        worktree: { type: 'string' },
        state: { type: 'string' },
        note: { type: 'string' },
        message: { type: 'string' },
        'author-name': { type: 'string' },
        'author-email': { type: 'string' },
        ready: { type: 'boolean' },
        'force-sensitive': { type: 'boolean' },
        path: { type: 'string' },
        prefix: { type: 'string' },
        content: { type: 'string' },
        file: { type: 'string' },
        'allow-invalid-json': { type: 'boolean' },
        staged: { type: 'boolean' },
        sha: { type: 'string' },
        mode: { type: 'string' },
        cleanup: { type: 'boolean' },
        force: { type: 'boolean' },
      },
    });
  } catch (err) {
    fail(`Invalid arguments: ${err.message}\nRun with --help for usage.`);
  }

  const v = parsed.values;
  if (v.help) {
    process.stdout.write(HELP);
    return;
  }

  let res;
  switch (command) {
    case 'manifest': {
      res = await apiRequest('GET', 'agent/manifest');
      break;
    }
    case 'repos': {
      res = await apiRequest('GET', 'overview');
      break;
    }
    case 'list': {
      res = await apiRequest('GET', 'agent/worktrees', { repoId: repoOpt(v) });
      if (res.ok && Array.isArray(res.data) && hostWorktreesDir) {
        const baseDir = await resolveWorktreesBaseDir();
        res.data = res.data.map((entry) => enrichWorktreeEntry(entry, baseDir));
      }
      break;
    }
    case 'claim': {
      res = await apiRequest('POST', 'agent/worktree/claim', {
        repoId: repoOpt(v),
        agentName: requireOpt(v, 'agent', '--agent'),
        task: requireOpt(v, 'task', '--task'),
        name: v.name,
        branch: v.branch,
        baseRef: v.base,
      });
      if (res.ok && res.data?.worktree && hostWorktreesDir) {
        const baseDir = await resolveWorktreesBaseDir();
        const enriched = enrichWorktreeEntry(res.data.worktree, baseDir);
        res.data = { ...res.data, worktree: enriched };
      }
      break;
    }
    case 'files':
    case 'read-file':
    case 'write-file':
    case 'delete-file': {
      const fields = { repoId: repoOpt(v), worktreePath: requireOpt(v, 'worktree', '--worktree') };
      if (command === 'files') {
        res = await apiRequest('GET', 'agent/worktree/files', { ...fields, prefix: v.prefix });
        break;
      }
      fields.path = requireOpt(v, 'path', '--path');
      if (command === 'write-file') {
        if ((v.content === undefined) === (v.file === undefined)) {
          fail('Provide exactly one of --content or --file (use --file - for stdin).');
        }
        try {
          fields.content = v.content ?? readFileSync(v.file === '-' ? 0 : v.file, 'utf8');
        } catch (err) {
          fail('Cannot read input file: ' + err.message);
        }
        if (v['allow-invalid-json']) fields.allowInvalidJson = true;
      }
      res = await apiRequest(command === 'read-file' ? 'GET' : 'POST',
        command === 'delete-file' ? 'agent/worktree/delete-file' : 'agent/worktree/file', fields);
      break;
    }
    case 'status': {
      const state = requireOpt(v, 'state', '--state').toUpperCase();
      if (!['WORKING', 'READY', 'MERGED', 'ABANDONED'].includes(state)) {
        fail(`Invalid --state "${state}". Expected WORKING, READY, MERGED, or ABANDONED.`);
      }
      res = await apiRequest('POST', 'agent/worktree/status', {
        repoId: repoOpt(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        status: state,
        note: v.note,
      });
      break;
    }
    case 'commit': {
      res = await apiRequest('POST', 'agent/worktree/commit', {
        repoId: repoOpt(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        message: requireOpt(v, 'message', '--message'),
        authorName: v['author-name'],
        authorEmail: v['author-email'],
        markReady: Boolean(v.ready),
        forceSensitive: Boolean(v['force-sensitive']),
      });
      break;
    }
    case 'diff': {
      res = await apiRequest('GET', 'diff', {
        repoId: repoOpt(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        path: requireOpt(v, 'path', '--path'),
      });
      break;
    }
    case 'semantic-diff': {
      res = await apiRequest('GET', 'diff/semantic', {
        repoId: repoOpt(v),
        path: requireOpt(v, 'path', '--path'),
        worktreePath: v.worktree,
        staged: v.staged ? 'true' : undefined,
        commitSha: v.sha,
      });
      break;
    }
    case 'conflicts': {
      res = await apiRequest('GET', 'conflicts', { repoId: repoOpt(v) });
      break;
    }
    case 'pr-link': {
      res = await apiRequest('GET', 'pr/link', {
        repoId: repoOpt(v),
        branch: requireOpt(v, 'branch', '--branch'),
        baseBranch: v.base,
        remote: v.remote,
      });
      break;
    }
    case 'promote': {
      const mode = (v.mode || 'merge').toLowerCase();
      if (!['merge', 'import', 'switch'].includes(mode)) {
        fail(`Invalid --mode "${mode}". Expected merge, import, or switch.`);
      }
      res = await apiRequest('POST', 'agent/worktree/promote', {
        repoId: repoOpt(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        mode,
        cleanup: Boolean(v.cleanup),
        force: Boolean(v.force),
      });
      break;
    }
    default:
      fail(`Unknown command "${command}". Run with --help for usage.`);
  }

  writeOut(res.data);
  if (!res.ok || (res.data && typeof res.data === 'object' && res.data.ok === false)) {
    process.exit(1);
  }
}

main().catch((err) => fail(err.message));
