#!/usr/bin/env node
import { createInterface } from 'node:readline';

const base = (process.env.IGNITION_URL || 'http://127.0.0.1:8088').replace(/\/+$/, '') + '/data/git-studio/api/';
const token = process.env.IGNITION_API_TOKEN;
const defaultRepo = process.env.IGNITION_DEFAULT_REPO;
const string = { type: 'string', minLength: 1 };
const flag = { type: 'boolean' };
const repo = { repoId: { ...string, description: 'Repository ID from manifest. Defaults to IGNITION_DEFAULT_REPO.' } };
const worktree = { ...repo, worktreePath: { ...string, description: 'Absolute linked path returned by the Gateway.' } };
const tools = new Map();

function tool(name, description, method, path, properties = {}, required = []) {
  name = 'ignition_git_' + name;
  const inputSchema = { type: 'object', properties, required, additionalProperties: false };
  tools.set(name, { method, path, definition: { name, description, inputSchema } });
}

tool('manifest', 'Discover initialized repositories and agent routes.', 'GET', 'agent/manifest');
tool('repos', 'List Gateway and project repositories with live Git status.', 'GET', 'overview');
tool('claim_worktree', 'Create an isolated branch and worktree on the Gateway host.', 'POST', 'agent/worktree/claim',
  { ...repo, agentName: string, task: string, name: string, branch: string, baseRef: string }, ['agentName', 'task']);
tool('list_worktrees', 'Inspect linked worktrees, ownership, changed resources and live conflicts.',
  'GET', 'agent/worktrees', repo);
tool('list_worktree_files', 'List safe files in a linked worktree, optionally filtering by relative prefix.',
  'GET', 'agent/worktree/files', { ...worktree, prefix: string }, ['worktreePath']);
tool('read_worktree_file', 'Read a linked worktree file up to 512 KiB. Check exists and binary before editing.',
  'GET', 'agent/worktree/file', { ...worktree, path: string }, ['worktreePath', 'path']);
tool('write_worktree_file', 'Atomically replace a linked worktree file with UTF-8 text up to 512 KiB. JSON validation is on by default.',
  'POST', 'agent/worktree/file', { ...worktree, path: string, content: { type: 'string' }, allowInvalidJson: flag },
  ['worktreePath', 'path', 'content']);
tool('delete_worktree_file', 'Delete one relative file from a linked worktree if it exists.',
  'POST', 'agent/worktree/delete-file', { ...worktree, path: string }, ['worktreePath', 'path']);
tool('commit_worktree', 'Stage and commit all changes in a linked worktree. Only override sensitive file warnings with approval.',
  'POST', 'agent/worktree/commit',
  { ...worktree, message: string, authorName: string, authorEmail: string, markReady: flag, forceSensitive: flag, force: flag },
  ['worktreePath', 'message']);
tool('set_worktree_status', 'Update worktree status and optional review note.', 'POST', 'agent/worktree/status',
  { ...worktree, status: { ...string, enum: ['WORKING', 'READY', 'MERGED', 'ABANDONED'] }, note: string },
  ['worktreePath', 'status']);
tool('diff_worktree', 'Compare a relative file or resource path between live and the linked worktree.',
  'GET', 'diff', { ...worktree, path: string }, ['worktreePath', 'path']);
tool('semantic_diff', 'Explain changes to an Ignition JSON resource.', 'GET', 'diff/semantic',
  { ...worktree, path: string, staged: flag, commitSha: string }, ['path']);
tool('conflicts', 'List unresolved merge paths and their base, ours, theirs and working content.',
  'GET', 'conflicts', repo);
tool('promote_worktree', 'Change live files and rescan. Merge by default, import differing resources, or switch to detached HEAD. Cleanup removes a clean linked tree after merge or import.',
  'POST', 'agent/worktree/promote',
  { ...worktree, mode: { ...string, enum: ['merge', 'import', 'switch'] }, cleanup: flag, force: flag, forceActiveDesigners: flag },
  ['worktreePath']);

function result(value, isError = false) {
  const text = JSON.stringify(value, (_, v) =>
    token && typeof v === 'string' ? v.replaceAll(token, '[redacted]') : v);
  return { content: [{ type: 'text', text }], isError };
}

async function call(entry, args) {
  const { method, path, definition: { inputSchema: schema } } = entry;
  if (!args || typeof args !== 'object' || Array.isArray(args)) return result('Expected an argument object', true);
  const fields = { ...args };
  if (schema.properties.repoId && !fields.repoId && defaultRepo) fields.repoId = defaultRepo;
  if (schema.required.some(key => !Object.hasOwn(fields, key))) return result('Missing required tool argument', true);
  for (const [key, value] of Object.entries(fields)) {
    if (!Object.hasOwn(schema.properties, key)) return result('Unknown tool argument', true);
    const spec = schema.properties[key];
    if (typeof value !== spec.type || (spec.minLength && !value.trim()) ||
        (spec.enum && !spec.enum.includes(value))) return result('Invalid ' + key, true);
  }
  try {
    const url = new URL(base + path);
    const headers = { Accept: 'application/json' };
    if (token) headers['X-Ignition-API-Token'] = token;
    const init = { method, headers, redirect: 'error', signal: AbortSignal.timeout(90000) };
    if (method === 'GET') url.search = new URLSearchParams(fields).toString();
    else {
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
  // A Gateway error or diff may itself contain a copy of the configured token.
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
  if (id === undefined) return; // Includes notifications/initialized.
  let response;
  switch (method) {
    case 'initialize': {
      const versions = ['2025-11-25', '2025-06-18', '2025-03-26', '2024-11-05'];
      response = {
        protocolVersion: versions.includes(params?.protocolVersion) ? params.protocolVersion : versions[0],
        capabilities: { tools: {} },
        serverInfo: { name: 'ignition-git-studio', version: '0.4.0' },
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
