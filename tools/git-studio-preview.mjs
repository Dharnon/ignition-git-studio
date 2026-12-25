#!/usr/bin/env node
/**
 * Zero-dependency Perspective Visual Preview Runner for Ignition Git Studio (v0.5.1).
 * Pure Node.js 22+ using headless Chromium over CDP and ./png-diff.mjs.
 */
import { spawn, execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import {
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { diffPngBuffers } from './png-diff.mjs';

const VIEW_PREFIX = 'com.inductiveautomation.perspective/views/';
const VIEW_SUFFIX = '/view.json';
const BEFORE_PROJECT = 'igs-preview-before';
const AFTER_PROJECT = 'igs-preview-after';
const MAX_PNG_BYTES = 1.5 * 1024 * 1024;
const MAX_BODY_BYTES = 4 * 1024 * 1024;

const VIEWPORT_PRESETS = {
  desktop: { name: 'desktop', width: 1366, height: 768 },
  mobile: { name: 'mobile', width: 390, height: 844 },
};

const HELP = `Ignition Git Studio Visual Preview Runner v0.5.1 (zero-dependency, Node 22+)

Environment:
  IGNITION_URL             Gateway base URL (default: http://127.0.0.1:8088)
  IGNITION_API_TOKEN       Ignition 8.3 API token (X-Ignition-API-Token)
  IGNITION_DEFAULT_REPO    Default repoId if --repo is omitted

Usage:
  git-studio-preview.mjs --repo <id> --worktree <path> [options]

Options:
  --url <url>                      Git Studio Gateway base URL
  --token <token>                  X-Ignition-API-Token (optional if using --username/--password)
  --username <user>                Ignition 8.3 WebUI username (optional 2-step IdP login via CDP)
  --password <pass>                Ignition 8.3 WebUI password
  --repo <repoId>                  Repository ID (required or IGNITION_DEFAULT_REPO)
  --worktree <worktreePath>        Linked worktree path on Gateway (required)
  --view <path>                    Single Perspective resourcePath or viewPath filter
  --viewports <list>               Comma-separated viewports (default: desktop,mobile)
  --sandbox-url <url>              Sandbox Ignition Gateway URL (default: same as --url)
  --sandbox-projects-dir <dir>     Host path to sandbox Ignition data/projects directory
  --sandbox-container <name>       Docker container name to seed via docker exec (as default user)
  --docker                         Enable disposable Docker sandbox mode (requires --docker-image)
  --docker-image <image>           Spin up disposable Ignition container, render, and remove on exit
  --chrome <path>                  Path to Chromium/Chrome executable (auto-detected if omitted)
  --dry-run                        Render & save PNGs locally without uploading to Gateway
  --out-dir <dir>                  Optional local directory to also write before/after/diff PNGs
  --note <text>                    Optional capture note attached to uploaded preview
  --renderer <name>                Renderer label (default: chromium-cdp)
  --threshold <int>                Pixel channel diff threshold (default: 12)
  --keep-sandbox-projects          Leave temporary igs-preview-* projects in sandbox
  --help, -h                       Show this help
`;

function createRedactor(secrets) {
  const list = secrets.filter((s) => typeof s === 'string' && s.length > 0);
  return function redact(val) {
    if (typeof val === 'string') {
      let out = val;
      for (const s of list) out = out.replaceAll(s, '[redacted]');
      return out;
    }
    return JSON.stringify(
      val,
      (_, v) => {
        if (typeof v !== 'string') return v;
        let out = v;
        for (const s of list) out = out.replaceAll(s, '[redacted]');
        return out;
      },
      2,
    );
  };
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function parseViewports(raw) {
  const items = (raw || 'desktop,mobile')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
  if (items.length === 0) throw new Error('At least one viewport is required');
  return items.map((item) => {
    const key = item.toLowerCase();
    if (VIEWPORT_PRESETS[key]) return VIEWPORT_PRESETS[key];
    const match = /^(\d{3,4})x(\d{3,4})$/.exec(key);
    if (!match) {
      throw new Error(`Invalid viewport "${item}". Expected desktop, mobile, or WxH (e.g. 1440x900).`);
    }
    return { name: key, width: Number(match[1]), height: Number(match[2]) };
  });
}

function normalizeViewResourcePath(input) {
  const cleaned = String(input || '').trim().replace(/\\/g, '/').replace(/^\/+/, '').replace(/\/+$/, '');
  if (!cleaned) return null;
  if (cleaned.startsWith(VIEW_PREFIX)) {
    return cleaned.endsWith(VIEW_SUFFIX) ? cleaned : `${cleaned}/view.json`;
  }
  const withoutTrailingView = cleaned.endsWith(VIEW_SUFFIX)
    ? cleaned.slice(0, -VIEW_SUFFIX.length)
    : cleaned;
  return `${VIEW_PREFIX}${withoutTrailingView}/view.json`;
}

function resourcePathToViewPath(resourcePath) {
  return resourcePath.slice(VIEW_PREFIX.length, -VIEW_SUFFIX.length);
}

function extractPerspectiveViewsFromList(entries) {
  const found = new Set();
  for (const item of entries || []) {
    const raw = typeof item === 'string'
      ? item
      : item?.resourcePath || item?.path || item?.file || '';
    const norm = String(raw).replace(/\\/g, '/').replace(/^\/+/, '');
    if (!norm.startsWith(VIEW_PREFIX)) continue;
    if (norm.endsWith('/resource.json') || norm.endsWith('/thumbnail.png')) continue;
    if (norm.endsWith(VIEW_SUFFIX)) {
      found.add(norm);
    } else if (!/\.[a-zA-Z0-9]+$/.test(norm)) {
      found.add(`${norm.replace(/\/+$/, '')}/view.json`);
    }
  }
  return Array.from(found).sort();
}

function detectChrome(explicit) {
  if (explicit) {
    if (!existsSync(explicit)) throw new Error(`Chrome binary not found: ${explicit}`);
    return explicit;
  }
  // Check Playwright cache first
  const cacheBase = process.env.PLAYWRIGHT_BROWSERS_PATH || path.join(homedir(), '.cache', 'ms-playwright');
  if (existsSync(cacheBase)) {
    try {
      const entries = readdirSync(cacheBase)
        .filter((d) => d.startsWith('chromium-'))
        .sort()
        .reverse();
      for (const entry of entries) {
        const subDir = path.join(cacheBase, entry);
        if (!existsSync(subDir)) continue;
        for (const sub of readdirSync(subDir)) {
          if (!sub.startsWith('chrome-linux')) continue;
          const candidate = path.join(subDir, sub, 'chrome');
          if (existsSync(candidate)) return candidate;
        }
      }
    } catch {
      // Ignore permission/read errors and fall back to PATH
    }
  }
  for (const bin of ['google-chrome', 'chromium', 'chromium-browser']) {
    try {
      const resolved = execFileSync('which', [bin], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
      if (resolved) return resolved;
    } catch {
      // Not on PATH
    }
  }
  throw new Error('Could not find Chromium/Chrome executable. Pass --chrome <path>.');
}

function safeFileSegment(viewPath) {
  return viewPath.replace(/[^a-zA-Z0-9._-]+/g, '_').replace(/^_+|_+$/g, '') || 'view';
}

function parseViewJsonSafe(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return null;
  try {
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
    return JSON.stringify(parsed, null, 2);
  } catch {
    return null;
  }
}

class CdpSession {
  constructor(wsUrl) {
    this.wsUrl = wsUrl;
    this.ws = null;
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = new Map();
  }

  async connect() {
    this.ws = new WebSocket(this.wsUrl);
    await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('CDP WebSocket connect timeout')), 15000);
      this.ws.addEventListener('open', () => {
        clearTimeout(timer);
        resolve();
      }, { once: true });
      this.ws.addEventListener('error', (err) => {
        clearTimeout(timer);
        reject(new Error(`CDP WebSocket error: ${err?.message || 'connection failed'}`));
      }, { once: true });
    });
    this.ws.addEventListener('message', (event) => {
      let msg;
      try {
        msg = JSON.parse(typeof event.data === 'string' ? event.data : String(event.data));
      } catch {
        return;
      }
      if (msg.id !== undefined) {
        const entry = this.pending.get(msg.id);
        if (entry) {
          this.pending.delete(msg.id);
          clearTimeout(entry.timer);
          if (msg.error) {
            entry.reject(new Error(`CDP ${entry.method} failed: ${msg.error.message || JSON.stringify(msg.error)}`));
          } else {
            entry.resolve(msg.result);
          }
        }
      } else if (msg.method) {
        const handlers = this.listeners.get(msg.method);
        if (handlers) {
          for (const h of handlers) h(msg.params);
        }
      }
    });
    this.ws.addEventListener('close', () => {
      for (const [, entry] of this.pending) {
        clearTimeout(entry.timer);
        entry.reject(new Error('CDP connection closed'));
      }
      this.pending.clear();
    });
  }

  on(method, handler) {
    if (!this.listeners.has(method)) this.listeners.set(method, []);
    this.listeners.get(method).push(handler);
  }

  clearListeners(method) {
    if (method) this.listeners.delete(method);
    else this.listeners.clear();
  }

  send(method, params = {}, timeoutMs = 30000) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`CDP timeout on ${method}`));
      }, timeoutMs);
      this.pending.set(id, { resolve, reject, method, timer });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }

  close() {
    if (this.ws) {
      try {
        this.ws.close();
      } catch {
        // Ignore close errors
      }
      this.ws = null;
    }
  }
}

async function launchChromium(chromePath) {
  const profileDir = mkdtempSync(path.join(tmpdir(), 'igs-preview-chrome-'));
  const proc = spawn(
    chromePath,
    [
      '--headless=new',
      '--no-sandbox',
      '--disable-gpu',
      '--disable-dev-shm-usage',
      '--disable-background-networking',
      '--disable-extensions',
      '--no-first-run',
      '--window-size=1440,900',
      '--remote-debugging-port=0',
      `--user-data-dir=${profileDir}`,
      'about:blank',
    ],
    { stdio: ['ignore', 'ignore', 'pipe'] },
  );

  const port = await new Promise((resolve, reject) => {
    let stderr = '';
    const timer = setTimeout(() => {
      proc.kill('SIGKILL');
      reject(new Error(`Timed out waiting for Chromium DevTools port. stderr: ${stderr.slice(-500)}`));
    }, 20000);

    proc.stderr.setEncoding('utf8');
    proc.stderr.on('data', (chunk) => {
      stderr += chunk;
      const match = /DevTools listening on ws:\/\/[^:]+:(\d+)\//.exec(stderr);
      if (match) {
        clearTimeout(timer);
        resolve(Number(match[1]));
      }
    });
    proc.once('exit', (code) => {
      clearTimeout(timer);
      reject(new Error(`Chromium exited early with code ${code}: ${stderr.slice(-500)}`));
    });
  });

  const listRes = await fetch(`http://127.0.0.1:${port}/json/list`, { signal: AbortSignal.timeout(10000) });
  const targets = await listRes.json();
  let pageTarget = targets.find((t) => t.type === 'page' && t.webSocketDebuggerUrl);
  if (!pageTarget) {
    const newRes = await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, {
      method: 'PUT',
      signal: AbortSignal.timeout(10000),
    });
    pageTarget = await newRes.json();
  }

  const cdp = new CdpSession(pageTarget.webSocketDebuggerUrl);
  await cdp.connect();
  await cdp.send('Page.enable');
  await cdp.send('Runtime.enable');
  await cdp.send('Network.enable');

  return {
    cdp,
    port,
    close() {
      cdp.close();
      try {
        proc.kill('SIGTERM');
      } catch {
        // Ignore
      }
      try {
        rmSync(profileDir, { recursive: true, force: true });
      } catch {
        // Ignore
      }
    },
  };
}

async function loginWithCdp(cdp, baseUrl, username, password) {
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: 1440,
    height: 900,
    deviceScaleFactor: 1,
    mobile: false,
  });
  await cdp.send('Page.navigate', { url: `${baseUrl}/app/home` });
  await sleep(2200);

  await cdp.send('Runtime.evaluate', {
    expression: `Array.from(document.querySelectorAll("button")).find(b => /no thanks|start from scratch/i.test(b.textContent || ""))?.click()`,
    returnByValue: true,
  });
  await sleep(400);
  await cdp.send('Runtime.evaluate', {
    expression: `Array.from(document.querySelectorAll("a,button")).find(e => /^log\\s*in$/i.test((e.textContent || "").trim()))?.click()`,
    returnByValue: true,
  });
  await sleep(1800);

  // Ignition 8.3 IdP login is a 2-step visible form (username -> Continue -> password -> Continue)
  let loggedIn = false;
  for (let s = 0; s < 12; s++) {
    const stateRes = await cdp.send('Runtime.evaluate', {
      expression: `(async () => {
        const href = location.href;
        if (href.includes("/app/")) {
          try {
            const sr = await fetch("/data/app/session", { credentials: "same-origin" });
            if (sr.ok) {
              const sjson = await sr.json();
              const hasUser = Boolean(sjson?.userPayload?.user?.userName || sjson?.user || sjson?.userName || sjson?.session?.user || sjson?.authenticated === true);
              const csrf = sjson?.csrfToken || sjson?.session?.csrfToken || "";
              if (hasUser && csrf) return { loggedIn: true, href, csrf };
            }
          } catch {}
        }
        return { loggedIn: false, href };
      })()`,
      awaitPromise: true,
      returnByValue: true,
    });
    const st = stateRes?.result?.value || { loggedIn: false, href: '' };
    if (st.loggedIn) {
      loggedIn = true;
      break;
    }
    if (st.href.includes('/app/')) {
      await cdp.send('Runtime.evaluate', {
        expression: `(() => {
          Array.from(document.querySelectorAll("button")).find(b => /no thanks|start from scratch/i.test(b.textContent || ""))?.click();
          Array.from(document.querySelectorAll("a,button")).find(e => /^log\\s*in$/i.test((e.textContent || "").trim()))?.click();
        })()`,
        returnByValue: true,
      });
      await sleep(1800);
      continue;
    }
    await cdp.send('Runtime.evaluate', {
      expression: `(() => {
        const set = (el, v) => {
          Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set.call(el, v);
          el.dispatchEvent(new Event("input", { bubbles: true }));
          el.dispatchEvent(new Event("change", { bubbles: true }));
        };
        const vis = (el) => el && el.getBoundingClientRect().width > 0;
        const u = document.querySelector("input[name=username], input#username");
        const pw = document.querySelector("input[name=password], input#password");
        if (vis(u) && !u.value) set(u, ${JSON.stringify(username)});
        if (vis(pw) && !pw.value) set(pw, ${JSON.stringify(password)});
        Array.from(document.querySelectorAll("button,a,div,span"))
          .find(e => e.children.length <= 2 && vis(e) && /^continue$/i.test((e.textContent || "").trim()))
          ?.click();
      })()`,
      returnByValue: true,
    });
    await sleep(1600);
  }
  if (!loggedIn) {
    throw new Error('CDP login did not establish an authenticated Ignition session');
  }

  // Extract session cookies + CSRF token from /data/app/session
  const cookieRes = await cdp.send('Network.getAllCookies');
  const host = new URL(baseUrl).hostname;
  const cookieHeader = (cookieRes?.cookies || [])
    .filter((c) => !c.domain || host === c.domain.replace(/^\./, '') || host.endsWith(c.domain))
    .map((c) => `${c.name}=${c.value}`)
    .join('; ');

  let csrfToken = '';
  try {
    const sessRes = await fetch(`${baseUrl}/data/app/session`, {
      headers: { Accept: 'application/json', Cookie: cookieHeader },
      signal: AbortSignal.timeout(10000),
    });
    if (sessRes.ok) {
      const sess = await sessRes.json();
      csrfToken = sess?.csrfToken || sess?.session?.csrfToken || sess?.data?.csrfToken || '';
    }
  } catch {
    // Session endpoint may not return csrfToken on all setups
  }

  return { cookieHeader, csrfToken };
}

function buildApiClient(baseUrl, auth) {
  const apiBase = `${baseUrl}/data/git-studio/api/`;
  return async function apiRequest(method, relPath, params = {}) {
    const url = new URL(relPath, apiBase);
    const headers = { Accept: 'application/json' };
    if (auth.token) headers['X-Ignition-API-Token'] = auth.token;
    if (auth.cookieHeader) headers.Cookie = auth.cookieHeader;
    if (auth.csrfToken && method !== 'GET') headers['X-CSRF-Token'] = auth.csrfToken;

    const init = {
      method,
      headers,
      redirect: 'error',
      signal: AbortSignal.timeout(90000),
    };

    if (method === 'GET') {
      for (const [k, v] of Object.entries(params)) {
        if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, String(v));
      }
    } else {
      headers['Content-Type'] = 'application/json';
      const bodyStr = JSON.stringify(params);
      if (Buffer.byteLength(bodyStr, 'utf8') > MAX_BODY_BYTES) {
        throw new Error(`Upload payload exceeds 4 MiB Gateway limit for ${relPath}`);
      }
      init.body = bodyStr;
    }

    const res = await fetch(url, init);
    const text = await res.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      throw new Error(`Expected JSON from ${url.pathname} (HTTP ${res.status}): ${text.slice(0, 200)}`);
    }
    return { ok: res.ok, status: res.status, data };
  };
}

function writeSyntheticProject(targetDir, projectName, title, views, styleClassesSrcDir) {
  const projDir = path.join(targetDir, projectName);
  rmSync(projDir, { recursive: true, force: true });
  mkdirSync(projDir, { recursive: true });

  writeFileSync(
    path.join(projDir, 'project.json'),
    JSON.stringify({
      title,
      description: 'Temporary isolated Ignition Git Studio visual preview project',
      enabled: true,
      inheritable: false,
    }, null, 2),
  );

  const pages = {};
  for (const view of views) {
    if (!view.json) continue;
    pages[`/preview/${view.index}`] = { viewPath: view.viewPath };
    const viewDir = path.join(projDir, 'com.inductiveautomation.perspective', 'views', ...view.viewPath.split('/'));
    mkdirSync(viewDir, { recursive: true });
    writeFileSync(path.join(viewDir, 'view.json'), view.json);
    writeFileSync(
      path.join(viewDir, 'resource.json'),
      JSON.stringify({
        scope: 'G',
        version: 1,
        restricted: false,
        overridable: true,
        files: ['view.json'],
      }, null, 2),
    );
  }

  const pageConfigDir = path.join(projDir, 'com.inductiveautomation.perspective', 'page-config');
  mkdirSync(pageConfigDir, { recursive: true });
  writeFileSync(path.join(pageConfigDir, 'config.json'), JSON.stringify({ pages, sharedDocks: {} }, null, 2));
  writeFileSync(
    path.join(pageConfigDir, 'resource.json'),
    JSON.stringify({
      scope: 'G',
      version: 1,
      restricted: false,
      overridable: true,
      files: ['config.json'],
    }, null, 2),
  );

  if (styleClassesSrcDir && existsSync(styleClassesSrcDir)) {
    const destStyles = path.join(projDir, 'com.inductiveautomation.perspective', 'style-classes');
    try {
      cpSync(styleClassesSrcDir, destStyles, { recursive: true });
    } catch {
      // Optional copy; ignore if inaccessible
    }
  }
}

function getContainerProjectsDir(containerName) {
  try {
    const out = execFileSync(
      'docker',
      ['exec', containerName, 'sh', '-c', 'echo "${IGNITION_PROJECTS_DIR:-/usr/local/bin/ignition/data/projects}"'],
      { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] },
    ).trim();
    if (out) return out;
  } catch {
    // Fall back to standard path
  }
  return '/usr/local/bin/ignition/data/projects';
}

async function seedContainerProjects(containerName, stageDir, projectsDir) {
  await new Promise((resolve, reject) => {
    const tar = spawn('tar', ['-C', stageDir, '-cf', '-', BEFORE_PROJECT, AFTER_PROJECT]);
    // Never pass -u 0: run as default container user (ignition)
    const dex = spawn('docker', ['exec', '-i', containerName, 'tar', '-C', projectsDir, '-xf', '-'], {
      stdio: ['pipe', 'ignore', 'pipe'],
    });
    let stderr = '';
    dex.stderr.setEncoding('utf8').on('data', (c) => { stderr += c; });
    tar.stdout.pipe(dex.stdin);
    tar.on('error', reject);
    dex.on('error', reject);
    dex.on('close', (code) => {
      if (code === 0) resolve();
      else reject(new Error(`Failed to seed container "${containerName}" (exit ${code}): ${stderr.trim()}`));
    });
  });
}

function cleanupContainerProjects(containerName, projectsDir) {
  try {
    execFileSync(
      'docker',
      ['exec', containerName, 'rm', '-rf', `${projectsDir}/${BEFORE_PROJECT}`, `${projectsDir}/${AFTER_PROJECT}`],
      { stdio: 'ignore' },
    );
  } catch {
    // Best-effort cleanup
  }
}

async function startDisposableContainer(image) {
  const name = `igs-preview-${randomBytes(4).toString('hex')}`;
  execFileSync(
    'docker',
    [
      'run', '-d',
      '--name', name,
      '-p', '127.0.0.1:0:8088',
      '-e', 'ACCEPT_IGNITION_EULA=Y',
      '-e', 'GATEWAY_ADMIN_USERNAME=admin',
      '-e', 'GATEWAY_ADMIN_PASSWORD=password',
      '-e', 'IGNITION_EDITION=standard',
      image,
    ],
    { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] },
  );

  const portOut = execFileSync('docker', ['port', name, '8088/tcp'], { encoding: 'utf8' }).trim();
  const match = /:(\d+)\s*$/.exec(portOut.split('\n')[0] || '');
  if (!match) {
    try { execFileSync('docker', ['rm', '-f', name], { stdio: 'ignore' }); } catch { /* ignore */ }
    throw new Error(`Could not determine mapped port for container ${name}: ${portOut}`);
  }
  const url = `http://127.0.0.1:${match[1]}`;

  // Wait for /StatusPing -> RUNNING
  const deadline = Date.now() + 180_000;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(`${url}/StatusPing`, { signal: AbortSignal.timeout(5000) });
      if (res.ok) {
        const body = await res.json();
        if (body?.state === 'RUNNING') return { name, url };
      }
    } catch {
      // Still booting
    }
    await sleep(2000);
  }

  try { execFileSync('docker', ['rm', '-f', name], { stdio: 'ignore' }); } catch { /* ignore */ }
  throw new Error(`Disposable container ${name} did not reach RUNNING within 180s`);
}

async function triggerRescanIfAvailable(sandboxUrl, auth, repoId) {
  const headers = { Accept: 'application/json' };
  if (auth.token) headers['X-Ignition-API-Token'] = auth.token;
  if (auth.cookieHeader) headers.Cookie = auth.cookieHeader;
  if (auth.csrfToken) headers['X-CSRF-Token'] = auth.csrfToken;
  try {
    await fetch(`${sandboxUrl}/data/api/v1/scan/projects`, {
      method: 'POST',
      headers,
      signal: AbortSignal.timeout(10000),
    });
  } catch {
    // Ignore if endpoint unavailable on older/restricted sandboxes
  }
  try {
    await fetch(`${sandboxUrl}/data/git-studio/api/rescan`, {
      method: 'POST',
      headers: { ...headers, 'Content-Type': 'application/json' },
      body: JSON.stringify(repoId ? { repoId } : {}),
      signal: AbortSignal.timeout(5000),
    });
  } catch {
    // Clean sandboxes may not have Git Studio installed; rely on Ignition auto-scan + retries
  }
}

async function capturePerspectivePage(cdp, url, viewport, redact) {
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: viewport.width,
    height: viewport.height,
    deviceScaleFactor: 1,
    mobile: viewport.width < 600,
  });

  const maxAttempts = 3;
  let lastError = null;

  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    let consoleErrors = 0;
    const errorSamples = [];
    const pushError = (msg) => {
      consoleErrors++;
      if (errorSamples.length < 10) {
        errorSamples.push(redact(String(msg || 'Unknown console error')).slice(0, 300));
      }
    };

    cdp.clearListeners('Runtime.consoleAPICalled');
    cdp.clearListeners('Runtime.exceptionThrown');
    cdp.on('Runtime.consoleAPICalled', (params) => {
      if (params?.type === 'error') {
        const text = (params.args || []).map((a) => a.value ?? a.description ?? '').filter(Boolean).join(' ');
        pushError(text || 'console.error');
      }
    });
    cdp.on('Runtime.exceptionThrown', (params) => {
      const desc = params?.exceptionDetails?.exception?.description
        || params?.exceptionDetails?.text
        || 'Uncaught exception';
      pushError(desc);
    });

    const startTime = Date.now();
    await cdp.send('Page.navigate', { url });

    // Poll until Perspective mounts (up to 20s)
    const deadline = Date.now() + 20_000;
    let mounted = false;
    let notFound = false;

    while (Date.now() < deadline) {
      await sleep(350);
      try {
        const probe = await cdp.send('Runtime.evaluate', {
          returnByValue: true,
          expression: `(() => {
            const bodyText = (document.body && document.body.innerText) || '';
            if (/Project Not Found|View Not Found|HTTP ERROR 404/i.test(bodyText)) {
              return { notFound: true, mounted: false };
            }
            const el = document.querySelector('[class*="psc-"], [data-component], [data-component-path], .ia_container');
            if (el) return { notFound: false, mounted: true };
            const app = document.querySelector('#app-container');
            if (app && app.children.length > 0 && !/Loading/i.test(bodyText.trim())) {
              return { notFound: false, mounted: true };
            }
            return { notFound: false, mounted: false };
          })()`,
        });
        const val = probe?.result?.value;
        if (val?.notFound) {
          notFound = true;
          break;
        }
        if (val?.mounted) {
          mounted = true;
          break;
        }
      } catch {
        // Page still navigating
      }
    }

    if (notFound && attempt < maxAttempts) {
      await sleep(2500);
      continue;
    }

    if (!mounted) {
      lastError = notFound
        ? new Error(`Perspective view not found at ${url} (project scan may not have picked up synthetic project)`)
        : new Error(`Perspective view did not mount within 20s at ${url}`);
      if (attempt < maxAttempts) {
        await sleep(2000);
        continue;
      }
      throw lastError;
    }

    // Allow fonts/layout/bindings to settle
    await sleep(600);
    const renderTimeMs = Date.now() - startTime;

    const metricsRes = await cdp.send('Runtime.evaluate', {
      returnByValue: true,
      expression: `(() => {
        let qualityWarnings = 0;
        const overlayEls = document.querySelectorAll('.ia_qualityOverlay, [data-component-quality]');
        for (const el of overlayEls) {
          const style = window.getComputedStyle(el);
          if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') continue;
          const q = (el.getAttribute('data-component-quality') || '').toLowerCase();
          if (el.classList.contains('ia_qualityOverlay') || /bad|error|uncertain/.test(q)) {
            qualityWarnings++;
          }
        }
        const badgeEls = document.querySelectorAll('[class*="overlay"], [title*="Bad_"], [title*="Error_"], [title*="Uncertain_"]');
        for (const el of badgeEls) {
          if (el.classList.contains('ia_qualityOverlay')) continue;
          const style = window.getComputedStyle(el);
          if (style.display === 'none' || style.visibility === 'hidden') continue;
          const txt = ((el.textContent || '') + ' ' + (el.getAttribute('title') || '')).trim();
          if (/\\b(Overlay|Error_|Bad_|Uncertain_)/.test(txt) && txt.length < 120) {
            qualityWarnings++;
          }
        }
        const horizontalOverflowPx = Math.max(0, Math.round(document.documentElement.scrollWidth - window.innerWidth));
        return { qualityWarnings, horizontalOverflowPx };
      })()`,
    });

    const domMetrics = metricsRes?.result?.value || { qualityWarnings: 0, horizontalOverflowPx: 0 };
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' });
    const pngBuffer = Buffer.from(shot.data, 'base64');

    return {
      pngBuffer,
      metrics: {
        width: viewport.width,
        height: viewport.height,
        consoleErrors,
        qualityWarnings: domMetrics.qualityWarnings || 0,
        horizontalOverflowPx: domMetrics.horizontalOverflowPx || 0,
        pixelDiffPercent: 0,
        renderTimeMs,
      },
      consoleErrorSamples: errorSamples,
    };
  }

  throw lastError || new Error(`Failed to capture ${url}`);
}

async function fetchViewBeforeAfter(apiRequest, repoId, worktreePath, resourcePath) {
  const diffRes = await apiRequest('GET', 'diff', { repoId, worktreePath, path: resourcePath });
  if (diffRes.status === 401 || diffRes.status === 403) {
    throw new Error(`Unauthorized reading diff for ${resourcePath} (HTTP ${diffRes.status})`);
  }
  let oldContent = null;
  let newContent = null;

  if (diffRes.ok && diffRes.data) {
    const d = diffRes.data;
    oldContent = d.oldContent ?? d.before ?? d.oldText ?? null;
    newContent = d.newContent ?? d.after ?? d.newText ?? null;
    if (Array.isArray(d.files) && d.files.length > 0 && oldContent === null && newContent === null) {
      const f = d.files.find((x) => x.path === resourcePath) || d.files[0];
      oldContent = f.oldContent ?? f.before ?? f.oldText ?? null;
      newContent = f.newContent ?? f.after ?? f.newText ?? null;
    }
  }

  // Fallback to reading current worktree file (e.g. brand-new added view)
  if (!newContent) {
    const fileRes = await apiRequest('GET', 'agent/worktree/file', {
      repoId,
      worktreePath,
      path: resourcePath,
    });
    if (fileRes.ok && fileRes.data?.exists !== false && typeof fileRes.data?.content === 'string') {
      newContent = fileRes.data.content;
    }
  }

  return {
    beforeJson: parseViewJsonSafe(oldContent),
    afterJson: parseViewJsonSafe(newContent),
  };
}

async function main() {
  let parsed;
  try {
    parsed = parseArgs({
      strict: true,
      allowPositionals: false,
      options: {
        help: { type: 'boolean', short: 'h' },
        url: { type: 'string' },
        token: { type: 'string' },
        username: { type: 'string' },
        password: { type: 'string' },
        repo: { type: 'string' },
        worktree: { type: 'string' },
        view: { type: 'string' },
        viewports: { type: 'string' },
        'sandbox-url': { type: 'string' },
        'sandbox-projects-dir': { type: 'string' },
        'sandbox-container': { type: 'string' },
        docker: { type: 'boolean' },
        'docker-image': { type: 'string' },
        chrome: { type: 'string' },
        'dry-run': { type: 'boolean' },
        'out-dir': { type: 'string' },
        note: { type: 'string' },
        renderer: { type: 'string' },
        threshold: { type: 'string' },
        'keep-sandbox-projects': { type: 'boolean' },
      },
    });
  } catch (err) {
    process.stderr.write(`Invalid arguments: ${err.message}\nRun with --help for usage.\n`);
    process.exit(1);
  }

  const v = parsed.values;
  if (v.help) {
    process.stdout.write(HELP);
    return;
  }

  const baseUrl = (v.url || process.env.IGNITION_URL || 'http://127.0.0.1:8088').replace(/\/+$/, '');
  const token = v.token || process.env.IGNITION_API_TOKEN || '';
  const username = v.username || '';
  const password = v.password || '';
  const repoId = (v.repo || process.env.IGNITION_DEFAULT_REPO || '').trim();
  const worktreePath = (v.worktree || '').trim();
  const dryRun = Boolean(v['dry-run']);
  const renderer = v.renderer || 'chromium-cdp';
  const threshold = v.threshold !== undefined ? Number(v.threshold) : 12;
  const redact = createRedactor([token, password]);

  if (!repoId) throw new Error('Missing required --repo <repoId> (or set IGNITION_DEFAULT_REPO).');
  if (!worktreePath) throw new Error('Missing required --worktree <worktreePath>.');
  if (!Number.isInteger(threshold) || threshold < 0 || threshold > 255) {
    throw new Error('Invalid --threshold (expected integer 0..255).');
  }
  if (v.docker && !v['docker-image'] && !v['sandbox-url'] && !v['sandbox-container']) {
    throw new Error('--docker requires --docker-image <image> (or pass --sandbox-url and --sandbox-container).');
  }

  const viewports = parseViewports(v.viewports);
  const chromePath = detectChrome(v.chrome);

  let disposableContainer = null;
  let browser = null;
  let stageDir = null;
  let activeContainerName = v['sandbox-container'] || '';
  let activeContainerProjectsDir = '';
  let seededHostProjectsDir = '';

  try {
    // Optionally spin up a disposable Docker container
    if (v['docker-image']) {
      disposableContainer = await startDisposableContainer(v['docker-image']);
      activeContainerName = disposableContainer.name;
    }

    const sandboxUrl = (
      disposableContainer?.url
      || v['sandbox-url']
      || baseUrl
    ).replace(/\/+$/, '');

    // Launch headless Chromium once for both optional WebUI login and rendering
    browser = await launchChromium(chromePath);

    // Prepare authentication against Git Studio Gateway
    const auth = { token, cookieHeader: '', csrfToken: '' };
    if (!token && username && password) {
      const sess = await loginWithCdp(browser.cdp, baseUrl, username, password);
      auth.cookieHeader = sess.cookieHeader;
      auth.csrfToken = sess.csrfToken;
    }

    const apiRequest = buildApiClient(baseUrl, auth);

    // Discover Perspective views + worktree SHAs
    let expectedHeadSha;
    let baseSha;
    let viewPaths = [];

    const wtRes = await apiRequest('GET', 'agent/worktrees', { repoId });
    if (wtRes.ok && Array.isArray(wtRes.data)) {
      const normTarget = worktreePath.replace(/\\/g, '/').replace(/\/+$/, '');
      const entry = wtRes.data.find((e) => {
        const p = String(e?.worktree?.path || e?.path || '').replace(/\\/g, '/').replace(/\/+$/, '');
        return p === normTarget;
      });
      if (entry) {
        expectedHeadSha = entry.worktree?.headSha || entry.headSha || undefined;
        baseSha = entry.meta?.baseSha || entry.baseSha || undefined;
        if (!v.view) {
          const list = entry.changedResources || entry.changes || entry.files || [];
          viewPaths = extractPerspectiveViewsFromList(list);
        }
      }
    }

    if (v.view) {
      const normalized = normalizeViewResourcePath(v.view);
      if (!normalized) throw new Error(`Invalid --view "${v.view}".`);
      viewPaths = [normalized];
    } else if (viewPaths.length === 0) {
      const resList = await apiRequest('GET', 'worktrees/resources', { repoId, worktreePath });
      if (resList.ok && resList.data) {
        const arr = Array.isArray(resList.data)
          ? resList.data
          : (resList.data.resources || resList.data.files || resList.data.changes || []);
        viewPaths = extractPerspectiveViewsFromList(arr);
      }
    }

    if (viewPaths.length === 0) {
      process.stdout.write(redact({
        ok: true,
        repoId,
        worktreePath,
        sandboxUrl,
        captures: [],
        message: 'No changed Perspective view.json resources found.',
      }) + '\n');
      return;
    }

    // Fetch before/after view JSON for each discovered view
    const views = [];
    for (let i = 0; i < viewPaths.length; i++) {
      const resourcePath = viewPaths[i];
      const viewPath = resourcePathToViewPath(resourcePath);
      const { beforeJson, afterJson } = await fetchViewBeforeAfter(apiRequest, repoId, worktreePath, resourcePath);
      if (!beforeJson && !afterJson) {
        continue;
      }
      views.push({
        index: i,
        resourcePath,
        viewPath,
        beforeJson,
        afterJson,
      });
    }

    if (views.length === 0) {
      process.stdout.write(redact({
        ok: true,
        repoId,
        worktreePath,
        sandboxUrl,
        captures: [],
        message: 'No valid Perspective view.json payloads available to render.',
      }) + '\n');
      return;
    }

    // Seed isolated synthetic projects
    const beforeViews = views.filter((x) => x.beforeJson).map((x) => ({
      index: x.index,
      viewPath: x.viewPath,
      json: x.beforeJson,
    }));
    const afterViews = views.filter((x) => x.afterJson).map((x) => ({
      index: x.index,
      viewPath: x.viewPath,
      json: x.afterJson,
    }));

    const sandboxProjectsDir = v['sandbox-projects-dir'];
    if (sandboxProjectsDir) {
      const styleSrc = path.join(worktreePath, 'com.inductiveautomation.perspective', 'style-classes');
      writeSyntheticProject(sandboxProjectsDir, BEFORE_PROJECT, 'IGS Preview (Before)', beforeViews, styleSrc);
      writeSyntheticProject(sandboxProjectsDir, AFTER_PROJECT, 'IGS Preview (After)', afterViews, styleSrc);
      seededHostProjectsDir = sandboxProjectsDir;
    } else if (activeContainerName) {
      stageDir = mkdtempSync(path.join(tmpdir(), 'igs-preview-stage-'));
      writeSyntheticProject(stageDir, BEFORE_PROJECT, 'IGS Preview (Before)', beforeViews, null);
      writeSyntheticProject(stageDir, AFTER_PROJECT, 'IGS Preview (After)', afterViews, null);
      activeContainerProjectsDir = getContainerProjectsDir(activeContainerName);
      await seedContainerProjects(activeContainerName, stageDir, activeContainerProjectsDir);
    } else {
      throw new Error(
        'Specify how to seed synthetic preview projects: --sandbox-projects-dir <dir>, --sandbox-container <name>, or --docker-image <image>.',
      );
    }

    // Give Ignition 8.3 a moment to scan newly seeded projects
    await triggerRescanIfAvailable(sandboxUrl, auth, repoId);
    await sleep(3000);

    const results = [];
    for (const view of views) {
      for (const vp of viewports) {
        let beforeCapture = null;
        let afterCapture = null;
        let diffResult = null;
        const consoleSamples = [];

        if (view.beforeJson) {
          const beforeUrl = `${sandboxUrl}/data/perspective/client/${BEFORE_PROJECT}/preview/${view.index}`;
          beforeCapture = await capturePerspectivePage(browser.cdp, beforeUrl, vp, redact);
          consoleSamples.push(...beforeCapture.consoleErrorSamples);
        }

        if (view.afterJson) {
          const afterUrl = `${sandboxUrl}/data/perspective/client/${AFTER_PROJECT}/preview/${view.index}`;
          afterCapture = await capturePerspectivePage(browser.cdp, afterUrl, vp, redact);
          consoleSamples.push(...afterCapture.consoleErrorSamples);
        }

        if (beforeCapture && afterCapture) {
          diffResult = diffPngBuffers(beforeCapture.pngBuffer, afterCapture.pngBuffer, { threshold });
          beforeCapture.metrics.pixelDiffPercent = diffResult.pixelDiffPercent;
          afterCapture.metrics.pixelDiffPercent = diffResult.pixelDiffPercent;
        }

        // Optionally write PNGs locally
        let savedFiles = null;
        if (v['out-dir']) {
          const targetDir = path.join(v['out-dir'], safeFileSegment(view.viewPath), vp.name);
          mkdirSync(targetDir, { recursive: true });
          savedFiles = {};
          if (beforeCapture) {
            const p = path.join(targetDir, 'before.png');
            writeFileSync(p, beforeCapture.pngBuffer);
            savedFiles.before = p;
          }
          if (afterCapture) {
            const p = path.join(targetDir, 'after.png');
            writeFileSync(p, afterCapture.pngBuffer);
            savedFiles.after = p;
          }
          if (diffResult) {
            const p = path.join(targetDir, 'diff.png');
            writeFileSync(p, diffResult.diffPng);
            savedFiles.diff = p;
          }
        }

        // Enforce Gateway 1.5 MiB per decoded PNG limit before uploading
        const checkPngLimit = (buf, label) => {
          if (buf && buf.length > MAX_PNG_BYTES) {
            throw new Error(`${label} PNG for ${view.viewPath} (${vp.name}) is ${buf.length} bytes (max ${MAX_PNG_BYTES}).`);
          }
        };

        let uploaded = false;
        let uploadResponse = null;
        if (!dryRun) {
          checkPngLimit(beforeCapture?.pngBuffer, 'before');
          checkPngLimit(afterCapture?.pngBuffer, 'after');
          checkPngLimit(diffResult?.diffPng, 'diff');

          const payload = {
            repoId,
            worktreePath,
            resourcePath: view.resourcePath,
            viewport: vp.name,
            renderer,
            consoleErrorSamples: consoleSamples.slice(0, 10),
          };
          if (expectedHeadSha) payload.expectedHeadSha = expectedHeadSha;
          if (baseSha) payload.baseSha = baseSha;
          if (v.note) payload.note = v.note;
          if (beforeCapture) {
            payload.beforePngBase64 = beforeCapture.pngBuffer.toString('base64');
            payload.beforeMetrics = beforeCapture.metrics;
          }
          if (afterCapture) {
            payload.afterPngBase64 = afterCapture.pngBuffer.toString('base64');
            payload.afterMetrics = afterCapture.metrics;
          }
          if (diffResult) {
            payload.diffPngBase64 = diffResult.diffPng.toString('base64');
          }

          const up = await apiRequest('POST', 'agent/worktree/preview', payload);
          if (!up.ok || up.data?.ok === false) {
            throw new Error(
              `Preview upload failed for ${view.resourcePath} (${vp.name}) [HTTP ${up.status}]: ${redact(up.data)}`,
            );
          }
          uploaded = true;
          uploadResponse = up.data?.capture?.id || up.data?.id || null;
        }

        results.push({
          resourcePath: view.resourcePath,
          viewPath: view.viewPath,
          viewport: vp.name,
          width: vp.width,
          height: vp.height,
          pixelDiffPercent: diffResult?.pixelDiffPercent ?? null,
          changedPixels: diffResult?.changedPixels ?? null,
          totalPixels: diffResult?.totalPixels ?? null,
          beforeMetrics: beforeCapture?.metrics ?? null,
          afterMetrics: afterCapture?.metrics ?? null,
          consoleErrorSamples: consoleSamples.slice(0, 10),
          uploaded,
          captureId: uploadResponse,
          savedFiles,
        });
      }
    }

    process.stdout.write(redact({
      ok: true,
      repoId,
      worktreePath,
      sandboxUrl,
      renderer,
      dryRun,
      captures: results,
    }) + '\n');
  } finally {
    if (browser) browser.close();
    if (stageDir) {
      try { rmSync(stageDir, { recursive: true, force: true }); } catch { /* ignore */ }
    }
    if (!v['keep-sandbox-projects']) {
      if (seededHostProjectsDir) {
        try {
          rmSync(path.join(seededHostProjectsDir, BEFORE_PROJECT), { recursive: true, force: true });
          rmSync(path.join(seededHostProjectsDir, AFTER_PROJECT), { recursive: true, force: true });
        } catch {
          // Best-effort cleanup
        }
      }
      if (activeContainerName && !disposableContainer && activeContainerProjectsDir) {
        cleanupContainerProjects(activeContainerName, activeContainerProjectsDir);
      }
    }
    if (disposableContainer) {
      try {
        execFileSync('docker', ['rm', '-f', disposableContainer.name], { stdio: 'ignore' });
      } catch {
        // Best-effort cleanup
      }
    }
  }
}

main().catch((err) => {
  const token = process.env.IGNITION_API_TOKEN || '';
  const msg = token ? String(err?.message || err).replaceAll(token, '[redacted]') : String(err?.message || err);
  process.stderr.write(msg + '\n');
  process.exit(1);
});
