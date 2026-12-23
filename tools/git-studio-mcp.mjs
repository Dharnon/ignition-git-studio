#!/usr/bin/env node
import { createInterface } from 'node:readline';

const base = (process.env.IGNITION_URL || 'http://127.0.0.1:8088').replace(/\/+$/, '') + '/data/git-studio/api/';
const token = process.env.IGNITION_API_TOKEN;
const defaultRepo = process.env.IGNITION_DEFAULT_REPO;
const string = { type: 'string', minLength: 1 };
const nonNegInt = { type: 'integer', minimum: 0 };
const nonNegNum = { type: 'number', minimum: 0 };
const flag = { type: 'boolean' };
const visualPreviewMetrics = {
  type: 'object',
  additionalProperties: false,
  properties: {
    width: nonNegInt,
    height: nonNegInt,
    consoleErrors: nonNegInt,
    qualityWarnings: nonNegInt,
    horizontalOverflowPx: nonNegNum,
    pixelDiffPercent: { type: 'number', minimum: 0, maximum: 100 },
    renderTimeMs: nonNegNum,
  },
};
const repo = { repoId: { ...string, description: 'Repository ID from manifest. Required (or set IGNITION_DEFAULT_REPO).' } };
const worktree = { ...repo, worktreePath: { ...string, description: 'Absolute linked path returned by the Gateway.' } };
const expectedHeadSha = { ...string, description: 'Optional optimistic concurrency guard matching current worktree HEAD SHA.' };
const tools = new Map();

function tool(name, description, method, path, properties = {}, required = []) {
  name = 'ignition_git_' + name;
  const inputSchema = { type: 'object', properties, required, additionalProperties: false };
  tools.set(name, { method, path, definition: { name, description, inputSchema } });
}

tool('manifest', 'Discover initialized allowed repositories and agent routes.', 'GET', 'agent/manifest');
tool('repos', 'List allowed project repositories with live Git status (gateway-data hidden for agents by default).', 'GET', 'overview');
tool('claim_worktree', 'Create an isolated branch and leased worktree on the Gateway host.', 'POST', 'agent/worktree/claim',
  {
    ...repo,
    agentName: string,
    task: string,
    name: string,
    branch: string,
    baseRef: string,
    reservedResources: { type: 'array', items: string, description: 'Optional Ignition resource paths reserved for this worktree.' },
  },
  ['agentName', 'task']);
tool('list_worktrees', 'Inspect linked worktrees owned by the caller, with changed resources and merge preview.',
  'GET', 'agent/worktrees', repo);
tool('list_worktree_files', 'List safe files in an owned linked worktree with pagination.',
  'GET', 'agent/worktree/files',
  { ...worktree, prefix: string, offset: nonNegInt, limit: { type: 'integer', minimum: 1, maximum: 500 } },
  ['worktreePath']);
tool('read_worktree_file', 'Read an owned linked worktree file up to 512 KiB. Check exists and binary before editing.',
  'GET', 'agent/worktree/file', { ...worktree, path: string }, ['worktreePath', 'path']);
tool('write_worktree_file', 'Atomically replace an allowed Ignition resource file with UTF-8 text up to 512 KiB. Strictly validates Ignition JSON and scans for secrets.',
  'POST', 'agent/worktree/file',
  { ...worktree, path: string, content: { type: 'string' }, expectedHeadSha },
  ['worktreePath', 'path', 'content']);
tool('delete_worktree_file', 'Delete one allowed Ignition resource file from an owned linked worktree if it exists.',
  'POST', 'agent/worktree/delete-file',
  { ...worktree, path: string, expectedHeadSha },
  ['worktreePath', 'path']);
tool('validate_worktree', 'Run strict Ignition structural validation and secret scanning on an owned linked worktree.',
  'GET', 'agent/worktree/validate', worktree, ['worktreePath']);
tool('merge_preview', 'Run an off-live 3-way merge preview and sibling overlap check without touching live files.',
  'GET', 'agent/worktree/merge-preview', worktree, ['worktreePath']);
tool('renew_lease', 'Extend the lease expiration timestamp for an owned linked worktree.',
  'POST', 'agent/worktree/renew-lease', worktree, ['worktreePath']);
tool('commit_worktree', 'Validate, scan for secrets, and commit all changes in an owned linked worktree.',
  'POST', 'agent/worktree/commit',
  { ...worktree, message: string, authorName: string, authorEmail: string, markReady: flag, expectedHeadSha },
  ['worktreePath', 'message']);
tool('set_worktree_status', 'Update owned worktree status (WORKING, READY, or ABANDONED) and optional review note.',
  'POST', 'agent/worktree/status',
  { ...worktree, status: { ...string, enum: ['WORKING', 'READY', 'ABANDONED'] }, note: string },
  ['worktreePath', 'status']);
tool('diff_worktree', 'Compare a relative file or resource path between live and an owned linked worktree.',
  'GET', 'diff', { ...worktree, path: string }, ['worktreePath', 'path']);
tool('semantic_diff', 'Explain changes to an Ignition JSON resource inside an owned linked worktree.',
  'GET', 'diff/semantic', { ...worktree, path: string, staged: flag, commitSha: string }, ['worktreePath', 'path']);
tool('conflicts', 'List unresolved merge paths and their base, ours, theirs and working content (reviewer/admin role required).',
  'GET', 'conflicts', repo);
tool('list_visual_previews', 'List stored Perspective visual preview captures (before/after/diff metadata) for an owned worktree.',
  'GET', 'agent/worktree/previews',
  { ...worktree, resourcePath: { ...string, description: 'Optional Perspective view resourcePath filter.' } },
  ['worktreePath']);
tool('upload_visual_preview', 'Upload Perspective visual preview PNG captures (base64, max 1.5 MiB each, 4 MiB body) and render metrics for an owned worktree.',
  'POST', 'agent/worktree/preview',
  {
    ...worktree,
    resourcePath: { ...string, description: 'Perspective view path: com.inductiveautomation.perspective/views/.../view.json' },
    viewport: { ...string, description: 'Viewport preset or dimensions (desktop, mobile, or WxH).' },
    expectedHeadSha,
    baseSha: string,
    renderer: string,
    note: string,
    beforePngBase64: { type: 'string', minLength: 1 },
    afterPngBase64: { type: 'string', minLength: 1 },
    diffPngBase64: { type: 'string', minLength: 1 },
    beforeMetrics: visualPreviewMetrics,
    afterMetrics: visualPreviewMetrics,
    consoleErrorSamples: { type: 'array', items: { type: 'string' } },
  },
  ['worktreePath', 'resourcePath', 'viewport']);

function result(value, isError = false) {
  const text = JSON.stringify(value, (_, v) =>
    token && typeof v === 'string' ? v.replaceAll(token, '[redacted]') : v);
  return { content: [{ type: 'text', text }], isError };
}

function validateValue(key, value, spec) {
  if (spec.type === 'integer') {
    if (!Number.isInteger(value)
        || (spec.minimum !== undefined && value < spec.minimum)
        || (spec.maximum !== undefined && value > spec.maximum)) {
      return 'Invalid ' + key;
    }
    return null;
  }
  if (spec.type === 'number') {
    if (typeof value !== 'number' || !Number.isFinite(value)
        || (spec.minimum !== undefined && value < spec.minimum)
        || (spec.maximum !== undefined && value > spec.maximum)) {
      return 'Invalid ' + key;
    }
    return null;
  }
  if (spec.type === 'array') {
    const itemSpec = spec.items || { type: 'string', minLength: 1 };
    if (!Array.isArray(value) || !value.every(item => validateValue(key, item, itemSpec) === null)) {
      return 'Invalid ' + key;
    }
    return null;
  }
  if (spec.type === 'object') {
    if (!value || typeof value !== 'object' || Array.isArray(value)) return 'Invalid ' + key;
    if (spec.properties) {
      for (const [subKey, subVal] of Object.entries(value)) {
        if (!Object.hasOwn(spec.properties, subKey)) {
          if (spec.additionalProperties === false) return 'Unknown tool argument: ' + key + '.' + subKey;
          continue;
        }
        const err = validateValue(key + '.' + subKey, subVal, spec.properties[subKey]);
        if (err) return err;
      }
    }
    return null;
  }
  if (typeof value !== spec.type || (spec.minLength && !value.trim()) ||
      (spec.enum && !spec.enum.includes(value))) return 'Invalid ' + key;
  return null;
}

async function call(entry, args) {
  const { method, path, definition: { inputSchema: schema } } = entry;
  if (!args || typeof args !== 'object' || Array.isArray(args)) return result('Expected an argument object', true);
  const fields = { ...args };
  if (schema.properties.repoId) {
    if (!fields.repoId && defaultRepo) fields.repoId = defaultRepo;
    if (typeof fields.repoId !== 'string' || !fields.repoId.trim()) {
      return result('Missing required repoId (pass repoId or set IGNITION_DEFAULT_REPO)', true);
    }
  }
  if (schema.required.some(key => !Object.hasOwn(fields, key))) return result('Missing required tool argument', true);
  for (const [key, value] of Object.entries(fields)) {
    if (!Object.hasOwn(schema.properties, key)) return result('Unknown tool argument: ' + key, true);
    const err = validateValue(key, value, schema.properties[key]);
    if (err) return result(err, true);
  }
  try {
    const url = new URL(base + path);
    const headers = { Accept: 'application/json' };
    if (token) headers['X-Ignition-API-Token'] = token;
    const init = { method, headers, redirect: 'error', signal: AbortSignal.timeout(90000) };
    if (method === 'GET') {
      for (const [k, v] of Object.entries(fields)) url.searchParams.set(k, String(v));
    } else {
      headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(fields);
    }
    const response = await fetch(url, init);
    const data = await response.json().catch(() => null);
    if (data === null) return result('Expected Gateway JSON (HTTP ' + response.status + ')', true);
    return result(path === 'overview' ? data.repos ?? data : data, !response.ok || data.ok === false);
  } catch {
    return result('Gateway request failed. Check IGNITION_URL and Gateway availability.', true);
  }
}

function send(frame) {
  const json = JSON.stringify(frame, (_, v) =>
    token && typeof v === 'string' ? v.replaceAll(token, '[redacted]') : v);
  process.stdout.write(json + '\n');
}

async function handle(line) {
  let request;
  try {
    request = JSON.parse(line);
  } catch {
    return send({ jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } });
  }
  const { id, method, params = {} } = request ?? {};
  const error = (code, message) => send({ jsonrpc: '2.0', id: id ?? null, error: { code, message } });
  if (request?.jsonrpc !== '2.0' || typeof method !== 'string') return error(-32600, 'Invalid request');
  if (id === undefined) return;
  let response;
  switch (method) {
    case 'initialize': {
      const versions = ['2025-11-25', '2025-06-18', '2025-03-26', '2024-11-05'];
      response = {
        protocolVersion: versions.includes(params?.protocolVersion) ? params.protocolVersion : versions[0],
        capabilities: { tools: {} },
        serverInfo: { name: 'ignition-git-studio', version: '0.5.0' },
      };
      break;
    }
    case 'ping': response = {}; break;
    case 'tools/list': response = { tools: Array.from(tools.values(), t => t.definition) }; break;
    case 'tools/call': {
      const entry = tools.get(params?.name);
      if (!entry) return error(-32602, 'Unknown tool');
      response = await call(entry, params.arguments ?? {});
      break;
    }
    default: return error(-32601, 'Method not found');
  }
  send({ jsonrpc: '2.0', id, result: response });
}

for await (const line of createInterface({ input: process.stdin, crlfDelay: Infinity })) {
  if (line.trim()) await handle(line);
}
