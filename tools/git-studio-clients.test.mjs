import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const cli = fileURLToPath(new URL('../.agents/skills/ignition-git-studio/scripts/git-studio-cli.mjs', import.meta.url));
const mcp = fileURLToPath(new URL('./git-studio-mcp.mjs', import.meta.url));
const token = 'mock-private-token';
const tree = { repoId: 'project:demo', worktreePath: '/gateway/git-worktrees/demo/qa test' };
const file = { ...tree, path: 'a & b/test.txt' };
const list = { ...tree, prefix: 'a & b/' };

async function mockGateway(t) {
  const calls = [];
  const server = createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    let body = '';
    req.setEncoding('utf8');
    for await (const chunk of req) body += chunk;
    calls.push([req.method, url.pathname, body ? JSON.parse(body) : Object.fromEntries(url.searchParams),
      req.headers['x-ignition-api-token']]);
    res.setHeader('content-type', 'application/json');
    res.end(JSON.stringify({ ok: true, content: 'echo ' + token }));
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => server.close());
  const env = { ...process.env, IGNITION_API_TOKEN: token, IGNITION_DEFAULT_REPO: tree.repoId,
    IGNITION_URL: 'http://127.0.0.1:' + server.address().port };
  async function run(script, args, stdin = '', expectedCode = 0) {
    const child = spawn(process.execPath, [script, ...args], { env });
    let stdout = '', stderr = '';
    child.stdout.setEncoding('utf8').on('data', data => { stdout += data; });
    child.stderr.setEncoding('utf8').on('data', data => { stderr += data; });
    child.stdin.end(stdin);
    const [code] = await once(child, 'close');
    assert.equal((stdout + stderr).includes(token), false);
    assert.equal(code, expectedCode, stderr);
    if (expectedCode) return stderr;
    assert.match(stdout, /\[redacted\]/);
    if (script === cli) return JSON.parse(stdout);
    return stdout.trim().split('\n').map(line => JSON.parse(line));
  }
  return { calls, run };
}

function request(method, path, fields) {
  return [method, '/data/git-studio/api/agent/worktree/' + path, fields, token];
}

test('MCP advertises v0.4.0 and 14 tools and forwards all four worktree operations', async t => {
  const { calls, run } = await mockGateway(t);
  const write = { ...file, content: '', allowInvalidJson: true };
  const requests = [{ method: 'initialize' }, { method: 'tools/list' },
    ...[['list_worktree_files', list], ['read_worktree_file', file],
      ['write_worktree_file', write], ['delete_worktree_file', file]].map(([name, args]) =>
      ({ method: 'tools/call', params: { name: 'ignition_git_' + name, arguments: args } }))];
  const frames = await run(mcp, [], requests.map((r, id) => JSON.stringify({ jsonrpc: '2.0', id, ...r })).join('\n') + '\n');
  assert.equal(frames[0].result.serverInfo.version, '0.4.0');
  assert.equal(frames[1].result.tools.length, 14);
  assert.equal(frames.length, 6);
  for (const frame of frames.slice(2)) {
    assert.equal(frame.result.isError, false);
    assert.equal(JSON.parse(frame.result.content[0].text).content, 'echo [redacted]');
  }
  assert.deepEqual(calls, [
    request('GET', 'files', list), request('GET', 'file', file),
    request('POST', 'file', write), request('POST', 'delete-file', file),
  ]);
});

test('CLI forwards relative paths, content, UTF-8 stdin and local files without exposing tokens', async t => {
  const { calls, run } = await mockGateway(t);
  const base = ['--worktree', tree.worktreePath];
  const target = [...base, '--path', file.path];
  const input = '  polígonos\n\n';
  await run(cli, ['files', ...base, '--prefix', list.prefix]);
  await run(cli, ['read-file', ...target]);
  await run(cli, ['write-file', ...target, '--content', '']);
  await run(cli, ['write-file', ...target, '--file', '-', '--allow-invalid-json'], input);
  await run(cli, ['write-file', ...target, '--file', cli]);
  await run(cli, ['delete-file', ...target]);
  assert.deepEqual(calls, [
    request('GET', 'files', list), request('GET', 'file', file),
    request('POST', 'file', { ...file, content: '' }),
    request('POST', 'file', { ...file, content: input, allowInvalidJson: true }),
    request('POST', 'file', { ...file, content: await readFile(cli, 'utf8') }),
    request('POST', 'delete-file', file),
  ]);
});

test('CLI rejects ambiguous or missing inputs locally and redacts stderr', async t => {
  const { calls, run } = await mockGateway(t);
  const args = ['write-file', '--worktree', tree.worktreePath, '--path', file.path];
  assert.match(await run(cli, args, '', 1), /exactly one/);
  assert.match(await run(cli, [...args, '--content', 'x', '--file', '-'], '', 1), /exactly one/);
  assert.match(await run(cli, [token], '', 1), /\[redacted\]/);
  assert.deepEqual(calls, []);
});
