import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { readFile, writeFile, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { crc32, decodePng, encodePng, diffPngBuffers } from './png-diff.mjs';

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
  async function run(script, args, stdin = '', expectedCode = 0, envOverride = env, expectRedacted = true) {
    const child = spawn(process.execPath, [script, ...args], { env: envOverride });
    let stdout = '', stderr = '';
    child.stdout.setEncoding('utf8').on('data', data => { stdout += data; });
    child.stderr.setEncoding('utf8').on('data', data => { stderr += data; });
    child.stdin.end(stdin);
    const [code] = await once(child, 'close');
    assert.equal((stdout + stderr).includes(token), false);
    assert.equal(code, expectedCode, stderr);
    if (expectedCode) return stderr;
    if (expectRedacted) assert.match(stdout, /\[redacted\]/);
    if (script === cli) return JSON.parse(stdout);
    return stdout.trim().split('\n').map(line => JSON.parse(line));
  }
  return { calls, run, env };
}

function request(method, path, fields) {
  return [method, '/data/git-studio/api/agent/worktree/' + path, fields, token];
}

test('MCP v0.5.1 advertises 18 hardened tools without promote or bypass flags', async t => {
  const { calls, run } = await mockGateway(t);
  const sha = '0123456789abcdef0123456789abcdef01234567';
  const write = { ...file, content: 'print(1)\n', expectedHeadSha: sha };
  const previewResource = 'com.inductiveautomation.perspective/views/Alarms/Banner/view.json';
  const previewMetrics = {
    width: 1366,
    height: 768,
    consoleErrors: 0,
    qualityWarnings: 1,
    horizontalOverflowPx: 0,
    pixelDiffPercent: 12.5,
    renderTimeMs: 420,
  };
  const uploadPreview = {
    ...tree,
    resourcePath: previewResource,
    viewport: 'desktop',
    expectedHeadSha: sha,
    renderer: 'chromium-cdp',
    note: 'Banner check',
    afterPngBase64: Buffer.from([1, 2, 3]).toString('base64'),
    afterMetrics: previewMetrics,
    consoleErrorSamples: [],
  };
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
      ['list_visual_previews', { ...tree, resourcePath: previewResource }],
      ['upload_visual_preview', uploadPreview],
    ].map(([name, args]) => ({
      method: 'tools/call',
      params: { name: 'ignition_git_' + name, arguments: args },
    })),
  ];
  const frames = await run(mcp, [], requests.map((r, id) => JSON.stringify({ jsonrpc: '2.0', id, ...r })).join('\n') + '\n');
  assert.equal(frames[0].result.serverInfo.version, '0.5.1');
  const toolList = frames[1].result.tools;
  assert.equal(toolList.length, 18);
  const names = toolList.map(tool => tool.name);
  assert.equal(names.includes('ignition_git_promote_worktree'), false);
  assert.equal(names.includes('ignition_git_list_visual_previews'), true);
  assert.equal(names.includes('ignition_git_upload_visual_preview'), true);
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
    request('GET', 'previews', { ...tree, resourcePath: previewResource }),
    request('POST', 'preview', uploadPreview),
  ]);
});

test('MCP validates nested visual preview metrics and rejects unknown fields', async t => {
  const { calls, run } = await mockGateway(t);
  const requests = [
    {
      method: 'tools/call',
      params: {
        name: 'ignition_git_upload_visual_preview',
        arguments: {
          ...tree,
          resourcePath: 'com.inductiveautomation.perspective/views/A/view.json',
          viewport: 'desktop',
          afterMetrics: { width: 100, bogus: 1 },
        },
      },
    },
    {
      method: 'tools/call',
      params: {
        name: 'ignition_git_upload_visual_preview',
        arguments: {
          ...tree,
          resourcePath: 'com.inductiveautomation.perspective/views/A/view.json',
          viewport: 'desktop',
          afterMetrics: { pixelDiffPercent: 150 },
        },
      },
    },
  ];
  const frames = await run(mcp, [], requests.map((r, id) => JSON.stringify({ jsonrpc: '2.0', id, ...r })).join('\n') + '\n', 0, undefined, false);
  assert.equal(frames[0].result.isError, true);
  assert.match(frames[0].result.content[0].text, /afterMetrics\.bogus/);
  assert.equal(frames[1].result.isError, true);
  assert.match(frames[1].result.content[0].text, /pixelDiffPercent/);
  assert.deepEqual(calls, []);
});

test('CLI forwards v0.5.1 commands, pagination, previews, and expectedHeadSha without exposing tokens', async t => {
  const { calls, run } = await mockGateway(t);
  const base = ['--worktree', tree.worktreePath];
  const target = [...base, '--path', file.path];
  const input = '  polígonos\n\n';
  const sha = 'abcdef0123456789abcdef0123456789abcdef01';
  const previewResource = 'com.inductiveautomation.perspective/views/Main/view.json';
  const tmpDir = await mkdtemp(path.join(tmpdir(), 'igs-cli-test-'));
  t.after(() => rm(tmpDir, { recursive: true, force: true }));
  const samplePng = encodePng(1, 1, Buffer.from([10, 20, 30, 255]));
  const samplePngPath = path.join(tmpDir, 'after.png');
  await writeFile(samplePngPath, samplePng);
  const sampleMetrics = { width: 1, height: 1, consoleErrors: 0, qualityWarnings: 0, horizontalOverflowPx: 0, pixelDiffPercent: 0, renderTimeMs: 55 };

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
  await run(cli, ['previews', ...base, '--resource', previewResource]);
  await run(cli, [
    'upload-preview', ...base,
    '--resource', previewResource,
    '--viewport', 'desktop',
    '--expected-sha', sha,
    '--after-file', samplePngPath,
    '--after-metrics', JSON.stringify(sampleMetrics),
    '--note', 'ok',
  ]);
  await run(cli, ['delete-preview', ...base, '--id', 'cap-1', '--expected-sha', sha]);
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
    request('GET', 'previews', { ...tree, resourcePath: previewResource }),
    request('POST', 'preview', {
      ...tree,
      resourcePath: previewResource,
      viewport: 'desktop',
      expectedHeadSha: sha,
      note: 'ok',
      afterPngBase64: samplePng.toString('base64'),
      afterMetrics: sampleMetrics,
    }),
    request('POST', 'preview/delete', { ...tree, id: 'cap-1', expectedHeadSha: sha }),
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

function buildRgbPngWithFilters(width, height, rgb) {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const makeChunk = (type, data) => {
    const out = Buffer.alloc(data.length + 12);
    out.writeUInt32BE(data.length, 0);
    out.write(type, 4, 'ascii');
    data.copy(out, 8);
    out.writeUInt32BE(crc32(out, 4, data.length + 8), data.length + 8);
    return out;
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // 8-bit
  ihdr[9] = 2; // RGB
  const bpp = 3;
  const stride = width * bpp;
  const raw = Buffer.alloc(height * (1 + stride));
  const paeth = (a, b, c) => {
    const p = a + b - c;
    const pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
    return pa <= pb && pa <= pc ? a : (pb <= pc ? b : c);
  };
  for (let y = 0; y < height; y++) {
    const filter = y % 5; // exercise 0=None, 1=Sub, 2=Up, 3=Avg, 4=Paeth
    const rowOut = y * (1 + stride);
    raw[rowOut] = filter;
    for (let i = 0; i < stride; i++) {
      const cur = rgb[y * stride + i];
      const left = i >= bpp ? rgb[y * stride + i - bpp] : 0;
      const up = y > 0 ? rgb[(y - 1) * stride + i] : 0;
      const upLeft = y > 0 && i >= bpp ? rgb[(y - 1) * stride + i - bpp] : 0;
      let pred = 0;
      if (filter === 1) pred = left;
      else if (filter === 2) pred = up;
      else if (filter === 3) pred = (left + up) >> 1;
      else if (filter === 4) pred = paeth(left, up, upLeft);
      raw[rowOut + 1 + i] = (cur - pred) & 0xff;
    }
  }
  return Buffer.concat([sig, makeChunk('IHDR', ihdr), makeChunk('IDAT', zlib.deflateSync(raw)), makeChunk('IEND', Buffer.alloc(0))]);
}

test('png-diff roundtrips RGBA and filtered RGB PNGs and computes diffs accurately', () => {
  const rgba = Buffer.from([
    255, 0, 0, 255,   0, 255, 0, 255,
    0, 0, 255, 255,   100, 150, 200, 128,
  ]);
  const png = encodePng(2, 2, rgba);
  assert.deepEqual(png.subarray(0, 8), Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]));
  const decoded = decodePng(png);
  assert.equal(decoded.width, 2);
  assert.equal(decoded.height, 2);
  assert.deepEqual(decoded.data, rgba);

  // RGB PNG exercising all 5 PNG scanline filter types (rows 0..4)
  const w = 3, h = 5;
  const rgb = Buffer.alloc(w * h * 3);
  for (let i = 0; i < rgb.length; i++) rgb[i] = (i * 37) & 0xff;
  const rgbPng = buildRgbPngWithFilters(w, h, rgb);
  const rgbDecoded = decodePng(rgbPng);
  assert.equal(rgbDecoded.width, w);
  assert.equal(rgbDecoded.height, h);
  for (let p = 0; p < w * h; p++) {
    assert.equal(rgbDecoded.data[p * 4], rgb[p * 3]);
    assert.equal(rgbDecoded.data[p * 4 + 1], rgb[p * 3 + 1]);
    assert.equal(rgbDecoded.data[p * 4 + 2], rgb[p * 3 + 2]);
    assert.equal(rgbDecoded.data[p * 4 + 3], 255);
  }

  // Identical images -> 0% changed
  const same = diffPngBuffers(png, png);
  assert.equal(same.changedPixels, 0);
  assert.equal(same.totalPixels, 4);
  assert.equal(same.pixelDiffPercent, 0);

  // Modified pixel -> magenta #F43F5E (244,63,94,255), unchanged -> dim grayscale
  const modified = Buffer.from(rgba);
  modified[0] = 0; // red channel 255 -> 0 on pixel (0,0)
  const diff = diffPngBuffers(png, encodePng(2, 2, modified));
  assert.equal(diff.changedPixels, 1);
  assert.equal(diff.totalPixels, 4);
  assert.equal(diff.pixelDiffPercent, 25);
  assert.deepEqual(diff.diffPng.subarray(0, 8), Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]));
  const diffDecoded = decodePng(diff.diffPng);
  assert.deepEqual([...diffDecoded.data.subarray(0, 4)], [244, 63, 94, 255]);
  // Pixel (1,0) unchanged (0,255,0,255) -> dim grayscale 35% lum
  const expectedLum = Math.round(0.587 * 255 * 0.35);
  assert.deepEqual([...diffDecoded.data.subarray(4, 8)], [expectedLum, expectedLum, expectedLum, 255]);

  // Mismatched dimensions: 2x2 vs 3x2 -> 2 out-of-bounds pixels painted cyan #38BDF8
  const wide = encodePng(3, 2, Buffer.from([
    255, 0, 0, 255,   0, 255, 0, 255,   1, 2, 3, 255,
    0, 0, 255, 255,   100, 150, 200, 128,   4, 5, 6, 255,
  ]));
  const mismatch = diffPngBuffers(png, wide);
  assert.equal(mismatch.width, 3);
  assert.equal(mismatch.height, 2);
  assert.equal(mismatch.totalPixels, 6);
  assert.equal(mismatch.changedPixels, 2);
  assert.equal(mismatch.pixelDiffPercent, 33.33);
  const mDecoded = decodePng(mismatch.diffPng);
  assert.deepEqual([...mDecoded.data.subarray(2 * 4, 3 * 4)], [56, 189, 248, 255]);
  assert.deepEqual([...mDecoded.data.subarray(5 * 4, 6 * 4)], [56, 189, 248, 255]);
});
