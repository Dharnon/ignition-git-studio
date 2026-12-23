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
const file = { ...tree, path: 'ignition/script-python/demo/code.py' };
const list = { ...tree, prefix: 'ignition/', offset: 0, limit: 50 };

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
  async function run(script, args, stdin = '', expectedCode = 0, envOverride = env) {
    const child = spawn(process.execPath, [script, ...args], { env: envOverride });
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
  return { calls, run, env };
}

function request(method, path, fields) {
  return [method, '/data/git-studio/api/agent/worktree/' + path, fields, token];
}

test('MCP v0.4.1 advertises 16 hardened tools without promote or bypass flags', async t => {
  const { calls, run } = await mockGateway(t);
  const sha = '0123456789abcdef0123456789abcdef01234567';
  const write = { ...file, content: 'print(1)\n', expectedHeadSha: sha };
  const requests = [
    { method: 'initialize' },
    { method: 'tools/list' },
    ...[
      ['list_worktree_files', list],
      ['read_worktree_file', file],
      ['write_worktree_file', write],
      ['delete_worktree_file', { ...file, expectedHeadSha: sha }],
      ['validate_worktree', tree],
      ['merge_preview', tree],
      ['renew_lease', tree],
    ].map(([name, args]) => ({
      method: 'tools/call',
      params: { name: 'ignition_git_' + name, arguments: args },
    })),
  ];
  const frames = await run(mcp, [], requests.map((r, id) => JSON.stringify({ jsonrpc: '2.0', id, ...r })).join('\n') + '\n');
  assert.equal(frames[0].result.serverInfo.version, '0.4.1');
  const toolList = frames[1].result.tools;
  assert.equal(toolList.length, 16);
  const names = toolList.map(tool => tool.name);
  assert.equal(names.includes('ignition_git_promote_worktree'), false);
  for (const tool of toolList) {
    for (const forbidden of ['allowInvalidJson', 'forceSensitive', 'force', 'forceActiveDesigners']) {
      assert.equal(Object.hasOwn(tool.inputSchema.properties, forbidden), false,
        `${tool.name} must not expose ${forbidden}`);
    }
  }
  const statusTool = toolList.find(tool => tool.name === 'ignition_git_set_worktree_status');
  assert.deepEqual(statusTool.inputSchema.properties.status.enum, ['WORKING', 'READY', 'ABANDONED']);
  for (const frame of frames.slice(2)) {
    assert.equal(frame.result.isError, false);
    assert.equal(JSON.parse(frame.result.content[0].text).content, 'echo [redacted]');
  }
  assert.deepEqual(calls, [
    request('GET', 'files', { ...tree, prefix: 'ignition/', offset: '0', limit: '50' }),
    request('GET', 'file', file),
    request('POST', 'file', write),
    request('POST', 'delete-file', { ...file, expectedHeadSha: sha }),
    request('GET', 'validate', tree),
    request('GET', 'merge-preview', tree),
    request('POST', 'renew-lease', tree),
  ]);
});

test('CLI forwards v0.4.1 commands, pagination, and expectedHeadSha without exposing tokens', async t => {
  const { calls, run } = await mockGateway(t);
  const base = ['--worktree', tree.worktreePath];
  const target = [...base, '--path', file.path];
  const input = '  polígonos\n\n';
  const sha = 'abcdef0123456789abcdef0123456789abcdef01';
  await run(cli, ['files', ...base, '--prefix', list.prefix, '--offset', '0', '--limit', '50']);
  await run(cli, ['read-file', ...target]);
  await run(cli, ['write-file', ...target, '--content', '']);
  await run(cli, ['write-file', ...target, '--file', '-', '--expected-sha', sha], input);
  await run(cli, ['write-file', ...target, '--file', cli]);
  await run(cli, ['delete-file', ...target, '--expected-sha', sha]);
  await run(cli, ['validate', ...base]);
  await run(cli, ['merge-preview', ...base]);
  await run(cli, ['renew-lease', ...base]);
  await run(cli, ['approve', ...base, '--expected-sha', sha]);
  assert.deepEqual(calls, [
    request('GET', 'files', { ...tree, prefix: 'ignition/', offset: '0', limit: '50' }),
    request('GET', 'file', file),
    request('POST', 'file', { ...file, content: '' }),
    request('POST', 'file', { ...file, content: input, expectedHeadSha: sha }),
    request('POST', 'file', { ...file, content: await readFile(cli, 'utf8') }),
    request('POST', 'delete-file', { ...file, expectedHeadSha: sha }),
    request('GET', 'validate', tree),
    request('GET', 'merge-preview', tree),
    request('POST', 'renew-lease', tree),
    request('POST', 'approve', { ...tree, expectedSha: sha }),
  ]);
});

test('CLI rejects missing repoId, bypass flags, and ambiguous inputs locally', async t => {
  const { calls, run, env } = await mockGateway(t);
  const noRepoEnv = { ...env };
  delete noRepoEnv.IGNITION_DEFAULT_REPO;
  assert.match(await run(cli, ['list'], '', 1, noRepoEnv), /Missing required repository ID/);
  const args = ['write-file', '--worktree', tree.worktreePath, '--path', file.path];
  assert.match(await run(cli, args, '', 1), /exactly one/);
  assert.match(await run(cli, [...args, '--content', 'x', '--file', '-'], '', 1), /exactly one/);
  assert.match(await run(cli, [...args, '--content', 'x', '--allow-invalid-json'], '', 1), /Invalid arguments/);
  assert.match(await run(cli, ['commit', '--worktree', tree.worktreePath, '--message', 'm', '--force-sensitive'], '', 1), /Invalid arguments/);
  assert.match(await run(cli, [token], '', 1), /\[redacted\]/);
  assert.deepEqual(calls, []);
});
