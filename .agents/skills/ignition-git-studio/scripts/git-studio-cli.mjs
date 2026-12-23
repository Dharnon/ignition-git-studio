#!/usr/bin/env node
/**
 * Zero-dependency CLI helper for Ignition Git Studio (v0.5.0).
 * Requires Node.js 22+. Works with any shell-capable AI agent without MCP setup.
 */
import path from 'node:path';
import { spawn } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';

const rawBase = (process.env.IGNITION_URL || 'http://127.0.0.1:8088').replace(/\/+$/, '');
const apiBase = `${rawBase}/data/git-studio/api/`;
const token = process.env.IGNITION_API_TOKEN || '';
const defaultRepo = process.env.IGNITION_DEFAULT_REPO || '';
const hostWorktreesDir = process.env.IGNITION_WORKTREES_HOST_DIR || '';

const HELP = `Ignition Git Studio CLI v0.5.0 (zero-dependency, Node 22+)

Environment:
  IGNITION_URL                 Gateway base URL (default: http://127.0.0.1:8088)
  IGNITION_API_TOKEN           Ignition 8.3 API token (X-Ignition-API-Token)
  IGNITION_DEFAULT_REPO        Default repoId (e.g. project:PlantSCADA). Required if --repo omitted.
  IGNITION_WORKTREES_HOST_DIR  Host directory bind-mounted to data/git-worktrees
                               (adds hostPath to claim/list output)

Usage:
  git-studio-cli.mjs <command> [options]

Commands:
  manifest
      Discover module version, allowed repoIds, worktreesBaseDir, and agent routes.
  repos
      List allowed repositories with live Git status.
  list --repo <id>
      List linked worktrees, ownership, leases, changed resources, and merge previews.
  claim --repo <id> --agent <name> --task <task> [--branch <b>] [--name <n>] [--base <ref>]
        [--reserved <path1,path2>]
      Claim an isolated branch and leased linked worktree.
  files --repo <id> --worktree <path> [--prefix <rel>] [--offset <n>] [--limit <n>]
      List safe files remotely with pagination (default limit 200, max 500).
  read-file --repo <id> --worktree <path> --path <rel>
      Return UTF-8 content and metadata (512 KiB maximum).
  write-file --repo <id> --worktree <path> --path <rel> (--content <text> | --file <localPath|->)
             [--expected-sha <sha>]
      Write UTF-8 text atomically with strict Ignition validation and secret scanning.
  delete-file --repo <id> --worktree <path> --path <rel> [--expected-sha <sha>]
      Delete one allowed Ignition resource file in the linked worktree.
  validate --repo <id> --worktree <path>
      Run strict Ignition structural validation and secret scanning on the worktree.
  merge-preview --repo <id> --worktree <path>
      Run an off-live 3-way merge preview and sibling overlap check.
  renew-lease --repo <id> --worktree <path>
      Extend the lease expiration for an owned linked worktree.
  status --repo <id> --worktree <path> --state <WORKING|READY|MERGED|ABANDONED> [--note <text>]
      Update worktree status and optional review note (agents: WORKING, READY, ABANDONED).
  commit --repo <id> --worktree <path> --message <msg> [--ready] [--author-name <n>]
         [--author-email <e>] [--expected-sha <sha>]
      Validate, scan for secrets, and commit all changes in a linked worktree.
  approve --repo <id> --worktree <path> [--expected-sha <sha>]
      Record SHA-bound approval for a READY worktree (human REVIEWER/ADMIN only).
  diff --repo <id> --worktree <path> --path <rel>
      Line diff comparing live vs linked worktree for a file or resource folder.
  semantic-diff --repo <id> --path <rel> [--worktree <path>] [--staged] [--sha <sha>]
      Semantic Ignition diff for Perspective views, tags/UDTs, manifests, and JSON config.
  conflicts --repo <id>
      List unresolved merge conflicts (human REVIEWER/RELEASER/ADMIN only).
  pr-link --repo <id> --branch <b> [--base <base>] [--remote <r>]
      Generate a PR/MR compare URL for the configured remote (human REVIEWER/RELEASER/ADMIN only).
  promote --repo <id> --worktree <path> [--mode merge|import|switch] [--expected-sha <sha>]
          [--cleanup] [--force]
      Promote an approved worktree to live with backup ref and rollback (human RELEASER/ADMIN only).
  previews --repo <id> --worktree <path> [--resource <viewResourcePath>]
      List stored Perspective visual preview captures for a worktree.
  upload-preview --repo <id> --worktree <path> --resource <viewResourcePath> --viewport <vp>
                 [--before-file <png>] [--after-file <png>] [--diff-file <png>]
                 [--before-metrics <json>] [--after-metrics <json>] [--console-errors <json>]
                 [--expected-sha <sha>] [--base-sha <sha>] [--renderer <name>] [--note <text>]
      Upload Perspective visual preview PNG captures and metrics (max 1.5 MiB/PNG, 4 MiB body).
  delete-preview --repo <id> --worktree <path> [--id <captureId>] [--expected-sha <sha>]
      Delete one or all visual preview captures for a worktree.
  render-preview [git-studio-preview.mjs options...]
      Delegate to tools/git-studio-preview.mjs to render Perspective before/after/diff PNGs.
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
    // Fall back to /git-worktrees/ marker detection.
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

function requireRepo(values) {
  const v = values.repo || defaultRepo;
  if (typeof v !== 'string' || !v.trim()) {
    fail('Missing required repository ID. Pass --repo <id> or set IGNITION_DEFAULT_REPO.');
  }
  return v.trim();
}

function parseOptionalInt(raw, flagName) {
  if (raw === undefined) return undefined;
  if (!/^\d+$/.test(raw)) fail(`Invalid ${flagName} "${raw}". Expected a non-negative integer.`);
  return Number.parseInt(raw, 10);
}

async function main() {
  const argv = process.argv.slice(2);
  if (argv.length === 0 || argv[0] === '--help' || argv[0] === '-h' || argv[0] === 'help') {
    process.stdout.write(HELP);
    return;
  }

  const command = argv[0];
  if (command === 'render-preview') {
    const scriptDir = path.dirname(fileURLToPath(import.meta.url));
    const candidates = [
      path.resolve(scriptDir, '../../../../tools/git-studio-preview.mjs'),
      path.resolve(process.cwd(), 'tools/git-studio-preview.mjs'),
    ];
    const previewScript = candidates.find((p) => existsSync(p));
    if (!previewScript) {
      fail('Could not locate tools/git-studio-preview.mjs. Run it directly with node.');
    }
    const child = spawn(process.execPath, [previewScript, ...argv.slice(1)], { stdio: 'inherit' });
    await new Promise((resolve, reject) => {
      child.on('error', reject);
      child.on('close', (code) => {
        if (code && code !== 0) process.exit(code);
        resolve();
      });
    });
    return;
  }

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
        reserved: { type: 'string' },
        worktree: { type: 'string' },
        state: { type: 'string' },
        note: { type: 'string' },
        message: { type: 'string' },
        'author-name': { type: 'string' },
        'author-email': { type: 'string' },
        'expected-sha': { type: 'string' },
        ready: { type: 'boolean' },
        path: { type: 'string' },
        prefix: { type: 'string' },
        offset: { type: 'string' },
        limit: { type: 'string' },
        content: { type: 'string' },
        file: { type: 'string' },
        staged: { type: 'boolean' },
        sha: { type: 'string' },
        mode: { type: 'string' },
        cleanup: { type: 'boolean' },
        force: { type: 'boolean' },
        resource: { type: 'string' },
        viewport: { type: 'string' },
        id: { type: 'string' },
        'base-sha': { type: 'string' },
        renderer: { type: 'string' },
        'before-file': { type: 'string' },
        'after-file': { type: 'string' },
        'diff-file': { type: 'string' },
        'before-metrics': { type: 'string' },
        'after-metrics': { type: 'string' },
        'console-errors': { type: 'string' },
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
      res = await apiRequest('GET', 'agent/worktrees', { repoId: requireRepo(v) });
      if (res.ok && Array.isArray(res.data) && hostWorktreesDir) {
        const baseDir = await resolveWorktreesBaseDir();
        res.data = res.data.map((entry) => enrichWorktreeEntry(entry, baseDir));
      }
      break;
    }
    case 'claim': {
      const reservedResources = v.reserved
        ? v.reserved.split(',').map((s) => s.trim()).filter(Boolean)
        : undefined;
      res = await apiRequest('POST', 'agent/worktree/claim', {
        repoId: requireRepo(v),
        agentName: requireOpt(v, 'agent', '--agent'),
        task: requireOpt(v, 'task', '--task'),
        name: v.name,
        branch: v.branch,
        baseRef: v.base,
        reservedResources,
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
      const fields = { repoId: requireRepo(v), worktreePath: requireOpt(v, 'worktree', '--worktree') };
      if (command === 'files') {
        res = await apiRequest('GET', 'agent/worktree/files', {
          ...fields,
          prefix: v.prefix,
          offset: parseOptionalInt(v.offset, '--offset'),
          limit: parseOptionalInt(v.limit, '--limit'),
        });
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
        if (v['expected-sha']) fields.expectedHeadSha = v['expected-sha'];
      }
      if (command === 'delete-file' && v['expected-sha']) {
        fields.expectedHeadSha = v['expected-sha'];
      }
      res = await apiRequest(
        command === 'read-file' ? 'GET' : 'POST',
        command === 'delete-file' ? 'agent/worktree/delete-file' : 'agent/worktree/file',
        fields,
      );
      break;
    }
    case 'validate': {
      res = await apiRequest('GET', 'agent/worktree/validate', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
      });
      break;
    }
    case 'merge-preview': {
      res = await apiRequest('GET', 'agent/worktree/merge-preview', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
      });
      break;
    }
    case 'renew-lease': {
      res = await apiRequest('POST', 'agent/worktree/renew-lease', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
      });
      break;
    }
    case 'status': {
      const state = requireOpt(v, 'state', '--state').toUpperCase();
      if (!['WORKING', 'READY', 'MERGED', 'ABANDONED'].includes(state)) {
        fail(`Invalid --state "${state}". Expected WORKING, READY, MERGED, or ABANDONED.`);
      }
      res = await apiRequest('POST', 'agent/worktree/status', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        status: state,
        note: v.note,
      });
      break;
    }
    case 'commit': {
      res = await apiRequest('POST', 'agent/worktree/commit', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        message: requireOpt(v, 'message', '--message'),
        authorName: v['author-name'],
        authorEmail: v['author-email'],
        markReady: Boolean(v.ready),
        expectedHeadSha: v['expected-sha'],
      });
      break;
    }
    case 'approve': {
      res = await apiRequest('POST', 'agent/worktree/approve', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        expectedSha: v['expected-sha'],
      });
      break;
    }
    case 'diff': {
      res = await apiRequest('GET', 'diff', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        path: requireOpt(v, 'path', '--path'),
      });
      break;
    }
    case 'semantic-diff': {
      res = await apiRequest('GET', 'diff/semantic', {
        repoId: requireRepo(v),
        path: requireOpt(v, 'path', '--path'),
        worktreePath: v.worktree,
        staged: v.staged ? 'true' : undefined,
        commitSha: v.sha,
      });
      break;
    }
    case 'conflicts': {
      res = await apiRequest('GET', 'conflicts', { repoId: requireRepo(v) });
      break;
    }
    case 'pr-link': {
      res = await apiRequest('GET', 'pr/link', {
        repoId: requireRepo(v),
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
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        mode,
        expectedSha: v['expected-sha'],
        cleanup: Boolean(v.cleanup),
        force: Boolean(v.force),
      });
      break;
    }
    case 'previews': {
      res = await apiRequest('GET', 'agent/worktree/previews', {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        resourcePath: v.resource,
      });
      break;
    }
    case 'upload-preview': {
      const fields = {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
        resourcePath: requireOpt(v, 'resource', '--resource'),
        viewport: requireOpt(v, 'viewport', '--viewport'),
      };
      if (v['expected-sha']) fields.expectedHeadSha = v['expected-sha'];
      if (v['base-sha']) fields.baseSha = v['base-sha'];
      if (v.renderer) fields.renderer = v.renderer;
      if (v.note) fields.note = v.note;
      const readPngB64 = (filePath, label) => {
        if (!filePath) return undefined;
        try {
          return readFileSync(filePath).toString('base64');
        } catch (err) {
          fail(`Cannot read ${label} PNG file: ${err.message}`);
        }
      };
      const parseJsonOpt = (raw, flagName) => {
        if (raw === undefined) return undefined;
        try {
          return JSON.parse(raw);
        } catch (err) {
          fail(`Invalid JSON for ${flagName}: ${err.message}`);
        }
      };
      const beforeB64 = readPngB64(v['before-file'], 'before');
      const afterB64 = readPngB64(v['after-file'], 'after');
      const diffB64 = readPngB64(v['diff-file'], 'diff');
      if (beforeB64) fields.beforePngBase64 = beforeB64;
      if (afterB64) fields.afterPngBase64 = afterB64;
      if (diffB64) fields.diffPngBase64 = diffB64;
      const beforeMetrics = parseJsonOpt(v['before-metrics'], '--before-metrics');
      const afterMetrics = parseJsonOpt(v['after-metrics'], '--after-metrics');
      const consoleErrors = parseJsonOpt(v['console-errors'], '--console-errors');
      if (beforeMetrics !== undefined) fields.beforeMetrics = beforeMetrics;
      if (afterMetrics !== undefined) fields.afterMetrics = afterMetrics;
      if (consoleErrors !== undefined) fields.consoleErrorSamples = consoleErrors;
      res = await apiRequest('POST', 'agent/worktree/preview', fields);
      break;
    }
    case 'delete-preview': {
      const fields = {
        repoId: requireRepo(v),
        worktreePath: requireOpt(v, 'worktree', '--worktree'),
      };
      if (v.id) fields.id = v.id;
      if (v['expected-sha']) fields.expectedHeadSha = v['expected-sha'];
      res = await apiRequest('POST', 'agent/worktree/preview/delete', fields);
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
