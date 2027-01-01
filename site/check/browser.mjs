// A headless Chromium, driven over a pipe. It gets the site from the files here, so no server runs and no request leaves this computer.
// Set CHROME_PATH to the browser.
import { spawn } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { extname, join } from 'node:path';

/** The site as a visitor gets it, and as a folder that is opened from the disk. */
export const site = 'https://marrow.test/', folder = new URL('..', import.meta.url).href;
const types = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.wasm': 'application/wasm', '.webp': 'image/webp', '.png': 'image/png', '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8' };

/** What a web host with these files answers. `changed` has another type or body for some of them. */
function answer(url, changed) {
  const path = new URL(url).pathname.slice(1), { type = types[extname(path)] ?? 'application/octet-stream', body } = changed[path] ?? {};
  try { return { responseCode: 200, responseHeaders: [{ name: 'content-type', value: type }], body: (body ?? readFileSync(new URL(path, folder))).toString('base64') }; }
  catch { return { responseCode: 404 }; }
}

export async function open() {
  const profile = mkdtempSync(join(tmpdir(), 'marrow-check-'));
  const chrome = spawn(process.env.CHROME_PATH, ['--headless=new', '--hide-scrollbars', '--no-first-run', '--remote-debugging-pipe', '--host-resolver-rules=MAP * ~NOTFOUND', `--user-data-dir=${profile}`, 'about:blank'], { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });
  const waiting = new Map(), hear = new Set();
  let id = 0, rest = '';
  chrome.stdio[4].setEncoding('utf8').on('data', chunk => {
    const parts = (rest + chunk).split('\0');
    rest = parts.pop();
    for (const part of parts) {
      const message = JSON.parse(part), wait = waiting.get(message.id);
      if (wait) { waiting.delete(message.id); message.error ? wait.no(Error(message.error.message)) : wait.yes(message.result); }
      else for (const listener of hear) listener(message);
    }
  });
  const send = (method, params = {}, sessionId) => new Promise((yes, no) => {
    waiting.set(++id, { yes, no });
    chrome.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
  });

  let granted = false, closing = false;
  /**
   * Opens a page after `prepare`, and waits until each demo runs its Blood code or has stopped.
   * On a `slow` connection, the scripts and the module arrive after the browser has painted the page.
   */
  async function tab({ width, height, scale = 1, touch = false, calm = false, script = true, slow = false, path = 'index.html', url = site + path, changed = {}, prepare }) {
    const { browserContextId } = await send('Target.createBrowserContext');
    if (granted) await send('Browser.grantPermissions', { origin: site.slice(0, -1), browserContextId, permissions: ['clipboardReadWrite', 'clipboardSanitizedWrite'] });
    const { targetId } = await send('Target.createTarget', { url: 'about:blank', browserContextId });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const call = (method, params) => send(method, params, sessionId);
    const event = (method, name) => new Promise(done => hear.add(m => { if (m.sessionId === sessionId && m.method === method && m.params.name === name) done(); }));
    const loaded = event('Page.loadEventFired'), painted = event('Page.lifecycleEvent', 'firstContentfulPaint');
    const problems = [];
    hear.add(async m => {
      if (m.sessionId !== sessionId) return;
      if (m.method === 'Runtime.exceptionThrown') problems.push(m.params.exceptionDetails.exception?.description ?? m.params.exceptionDetails.text);
      if (m.method === 'Runtime.consoleAPICalled' && ['error', 'warning'].includes(m.params.type)) problems.push(m.params.args.map(a => a.value).join(' '));
      if (m.method === 'Network.responseReceived' && m.params.response.status >= 400) problems.push(`${m.params.response.status} ${m.params.response.url}`);
      if (m.method === 'Network.requestWillBeSent' && ![site, folder, 'data:'].some(start => m.params.request.url.startsWith(start))) problems.push(`outside request ${m.params.request.url}`);
      if (m.method === 'Fetch.requestPaused') {
        if (slow && /\.(js|wasm)$/.test(m.params.request.url)) await painted;
        // The browser can close while the page still waits for files.
        await call('Fetch.fulfillRequest', { requestId: m.params.requestId, ...answer(m.params.request.url, changed) }).catch(error => { if (!closing) throw error; });
      }
    });
    await Promise.all(['Page', 'Runtime', 'Network'].map(domain => call(domain + '.enable')));
    await call('Fetch.enable', { patterns: [{ urlPattern: site + '*' }] });
    await call('Emulation.setFocusEmulationEnabled', { enabled: true });
    await call('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: scale, mobile: touch });
    if (touch) await call('Emulation.setTouchEmulationEnabled', { enabled: true });
    if (calm) await call('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
    if (!script) await call('Emulation.setScriptExecutionDisabled', { value: true });
    await call('Page.setLifecycleEventsEnabled', { enabled: true });
    await prepare?.(call);
    await call('Page.navigate', { url });
    await loaded;
    const run = async (fn, ...args) => {
      const { result, exceptionDetails } = await call('Runtime.evaluate', { expression: `(${fn})(${args.map(a => JSON.stringify(a)).join(',')})`, awaitPromise: true, returnByValue: true, userGesture: true });
      if (exceptionDetails) throw Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
      return result.value;
    };
    const wait = ms => new Promise(done => setTimeout(done, ms));
    const key = async (name, more = {}) => {
      const codes = { Tab: 9, Enter: 13, ' ': 32, ArrowRight: 39, ArrowLeft: 37, ArrowUp: 38, ArrowDown: 40, Home: 36, End: 35, Escape: 27 };
      const event = { key: name, code: name === ' ' ? 'Space' : name, windowsVirtualKeyCode: codes[name], ...(name === 'Enter' && { text: '\r' }), ...(name === ' ' && { text: ' ' }), ...more };
      await call('Input.dispatchKeyEvent', { type: 'keyDown', ...event });
      await call('Input.dispatchKeyEvent', { type: 'keyUp', ...event });
    };
    /** Clicks the middle of an element with the mouse. */
    const click = async selector => {
      const at = await run(selector => {
        const element = document.querySelector(selector);
        element.scrollIntoView({ block: 'center', behavior: 'instant' });
        const { x, y, width, height } = element.getBoundingClientRect();
        return { x: x + width / 2, y: y + height / 2 };
      }, selector);
      for (const type of ['mousePressed', 'mouseReleased']) await call('Input.dispatchMouseEvent', { type, ...at, button: 'left', clickCount: 1 });
    };
    const shot = async (file, clip) => {
      const { data } = await call('Page.captureScreenshot', { format: file.endsWith('.png') ? 'png' : 'jpeg', ...(file.endsWith('.jpg') && { quality: 86 }), ...(clip && { clip: { ...clip, scale: 1 }, captureBeyondViewport: true }) });
      (await import('node:fs')).writeFileSync(file, Buffer.from(data, 'base64'));
    };
    if (script) await run(async () => {
      const waits = () => document.querySelector('[data-bw-island=demo]:not([data-bw-hydrated], .stopped)');
      for (let tries = 0; waits(); tries++) { if (tries > 500) throw Error('A demo neither runs nor says that it stopped'); await new Promise(done => setTimeout(done, 10)); }
    });
    return { call, run, wait, key, click, shot, problems, close: () => send('Target.closeTarget', { targetId }) };
  }
  const close = async () => { closing = true; await send('Browser.close').catch(() => {}); await new Promise(done => chrome.exitCode === null ? chrome.once('exit', done) : done()); rmSync(profile, { recursive: true, force: true, maxRetries: 5 }); };
  /** Lets pages of the site read the clipboard. */
  const grant = () => { granted = true; };
  return { tab, close, grant };
}
