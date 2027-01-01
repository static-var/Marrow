// Makes Blood run out of memory, which is a real trap, and checks what the page then says about each demo.
// It does so on a web host and in a page that is opened as a file, because the browser hides the error from that page.
// The page finds a trap through WebAssembly.instantiate, so this also checks that it gives that function back.
// CHROME_PATH=<browser> node demos/trap.mjs
import { folder, open } from '../check/browser.mjs';

const browser = await open(), results = [];
const expect = (what, actual, wanted) => {
  const ok = JSON.stringify(actual) === JSON.stringify(wanted);
  results.push({ ok, line: `${ok ? 'pass' : 'FAIL'}  ${what}${ok ? '' : `\n        got  ${JSON.stringify(actual)}\n        want ${JSON.stringify(wanted)}`}` });
};

/**
 * Runs before the scripts of the page. `fill` takes all memory of the module, and demo number `full` starts without any.
 * blood-web starts a demo with the call `OPEN`. With `late`, another script wraps `instantiate` while the demos start.
 * `expected` is the function that the page must leave there.
 */
function prepare({ full, late }) {
  const { instantiate } = WebAssembly, OPEN = 1;
  let started = 0;
  window.expected = WebAssembly.instantiate = async (...source) => {
    const { exports } = await instantiate(...source);
    if (late) {
      const current = WebAssembly.instantiate;
      window.expected = WebAssembly.instantiate = (...source) => current(...source);
    }
    window.fill = () => { for (let size = 2 ** 30; size >= 16; size /= 2) while (exports.blood_alloc(size, 16)); };
    return { exports: { ...exports, bw_call(op, ...input) {
      if (op === OPEN && ++started === full) fill();
      return exports.bw_call(op, ...input);
    } } };
  };
}
const visit = (url, options = {}) => browser.tab({ width: 1440, height: 900, url, prepare: call => call('Page.addScriptToEvaluateOnNewDocument', { source: `(${prepare})(${JSON.stringify(options)})` }) });

/** What the note of each demo says, and whether its control works. */
const seen = tab => tab.run(() => ['#call', '#text', '#packages'].map(section => {
  const { innerText: note } = document.querySelector(`${section} .states`), { disabled } = document.querySelector(`${section} [data-bw-island=demo] input`);
  return `${/n’t running now/.test(note) ? 'stopped' : 'runs'}, ${disabled ? 'off' : 'on'}`;
}));
const RUNS = 'runs, on', STOPPED = 'stopped, off';
const restored = tab => tab.run(() => WebAssembly.instantiate === expected);

const controls = {
  '#celsius': tab => tab.key('ArrowRight'),
  '#words': tab => tab.call('Input.insertText', { text: 'a' }),
  '#gain': tab => tab.key('ArrowRight'),
};
async function trap(tab, id) {
  await tab.run(id => { fill(); document.querySelector(id).focus(); }, id);
  await controls[id](tab);
}

/** All demos share one instance of the module, so a trap in one of them stops every demo. */
async function trapped(where, url, id) {
  const tab = await visit(url), what = `${where}, a trap from ${id}`;
  expect(`${what}: every demo runs before it`, await seen(tab), [RUNS, RUNS, RUNS]);
  await trap(tab, id);
  expect(`${what}: every demo says that it stopped, and its control is off`, await seen(tab), [STOPPED, STOPPED, STOPPED]);
  expect(`${what}: the browser still reports it`, tab.problems.some(problem => problem.includes('RuntimeError')) || tab.problems, true);
  // The page speaks after 700 ms. Its own clock runs both timers in order, also on a busy computer.
  const heard = await tab.run(() => new Promise(done => setTimeout(() => done(document.querySelector('#status').textContent), 800)));
  expect(`${what}: a screen reader hears the note of this demo`, heard, await tab.run(id => document.querySelector(`section:has(${id}) .is-stopped`).textContent, id));
  expect(`${what}: it hears what is off and what to do`, /n’t running now, so the (slider|field) is off\. Reload the page to try again\.$/.test(heard) || heard, true);
}

/** The first demo loses its instance when the second one traps. The third one starts later and gets a new instance. */
async function starting(where, url) {
  const tab = await visit(url, { full: 2 }), what = `${where}, a trap while the second demo starts`;
  expect(`${what}: only the third one runs`, await seen(tab), [STOPPED, STOPPED, RUNS]);
  expect(`${what}: WebAssembly.instantiate is the original after it`, await restored(tab), true);
  await trap(tab, '#gain');
  expect(`${what}: the next trap stops the third one`, await seen(tab), [STOPPED, STOPPED, STOPPED]);
}

/** The page wraps `WebAssembly.instantiate` only while the demos start, and leaves the function of a later script alone. */
async function started(where, url) {
  expect(`${where}, after the start: WebAssembly.instantiate is the original`, await restored(await visit(url)), true);
  expect(`${where}, after the start: WebAssembly.instantiate is the one from a later script`, await restored(await visit(url, { late: true })), true);
}

/** This file is a module, so it fails as a plain script. A page that is opened as a file can't tell that error from a trap. */
async function unrelated(where, url) {
  const tab = await visit(url);
  const message = await tab.run(() => new Promise(done => {
    addEventListener('error', event => done(event.message), { once: true });
    document.head.append(Object.assign(document.createElement('script'), { src: 'demos/trap.mjs' }));
  }));
  expect(`${where}, another error (${message}): every demo still runs`, await seen(tab), [RUNS, RUNS, RUNS]);
}

try {
  await Promise.all([['Hosted'], ['Opened as a file', folder + 'index.html']].flatMap(([where, url]) => [
    ...Object.keys(controls).map(id => trapped(where, url, id)), starting(where, url), started(where, url), unrelated(where, url),
  ]));
} finally { await browser.close(); }
const failed = results.filter(result => !result.ok).length;
console.log(results.map(result => result.line).sort().join('\n') + `\n\n${results.length - failed} passed, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
