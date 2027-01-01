// Compares the demos with the output of the real plugin, and checks what the page says when their Blood code doesn't run.
// CHROME_PATH=<browser> node check/demos.mjs
import { readFileSync } from 'node:fs';
import { folder, open } from './browser.mjs';

const load = name => readFileSync(new URL(name, import.meta.url), 'utf8');
const known = { F: [], W: [], G: [] };
let average;
for (const line of load('plugin-output.txt').split('\n')) {
  const [kind, ...values] = line.replaceAll('\\t', '\t').split('|');
  if (kind === 'A') average = values[0];
  known[kind]?.push(kind === 'W' ? [values[0], values[1], values[2] === 'no trap' ? average : null, values[3].slice(1, -1)] : values);
}

const browser = await open(), results = [];
const expect = (what, actual, wanted) => {
  const ok = JSON.stringify(actual) === JSON.stringify(wanted);
  results.push({ ok, line: `${ok ? 'pass' : 'FAIL'}  ${what}${ok ? '' : `\n        got  ${JSON.stringify(actual)}\n        want ${JSON.stringify(wanted)}`}` });
};

const visit = options => browser.tab({ width: 1440, height: 900, ...options });
/** A number as the page writes it, and a `Double` from Kotlin with the one decimal that the page shows. */
const signed = number => number.replace('-', '−'), rounded = double => signed(Number(double).toFixed(1));

/** What a visitor sees: the note of each demo, whether its control works, and its results. */
const seen = tab => tab.run(() => ['#call', '#text', '#packages'].map(section => {
  const get = selector => document.querySelector(`${section} ${selector}`);
  return { note: get('.states').innerText.trim(), off: get('[data-bw-island=demo] input').disabled };
}));
const fromBuild = tab => tab.run(() => [document.querySelector('#fahrenheit-out').value, ...['count', 'average', 'tidy'].map(id => document.querySelector('#words-' + id).textContent), document.querySelector('#wave .limited').getAttribute('d').split('M').length - 1]);
const BUILT = ['98.6', '6', '4', 'Blood says héllo to Kotlin 👋', 5];
const everyDemo = (state, off) => state.every(demo => demo.off === off);

async function running(name, options) {
  const tab = await visit(options), state = await seen(tab);
  expect(`${name}: every control works`, everyDemo(state, false), true);
  expect(`${name}: the notes say that Blood runs in the browser`, state.map(demo => /browser/.test(demo.note) && !/JavaScript|isn’t|aren’t/.test(demo.note)), [true, true, true]);

  expect(`${name}: ${known.F.length} temperatures are the ones from Kotlin with one decimal, on the screen and spoken`, await tab.run(values => {
    const slider = document.querySelector('#celsius');
    return values.map(value => { slider.value = value; slider.dispatchEvent(new Event('input', { bubbles: true })); return [document.querySelector('#celsius-out').value, document.querySelector('#fahrenheit-out').value, slider.getAttribute('aria-valuetext')]; });
  }, known.F.map(([celsius]) => celsius)), known.F.map(([c, f]) => [signed(c), rounded(f), `${signed(c)} degrees Celsius is ${rounded(f)} degrees Fahrenheit`]));

  const texts = [...known.W, ['é', '1', '2', 'é'], ['a\u00a0b', '1', '4', 'a\u00a0b']];
  expect(`${name}: ${texts.length} texts have the results from Kotlin`, await tab.run(values => {
    const field = document.querySelector('#words'), text = id => document.querySelector('#words-' + id).textContent;
    return values.map(value => {
      field.value = value; field.dispatchEvent(new Event('input', { bubbles: true }));
      const mean = document.querySelector('#words-average');
      const bytes = [...document.querySelectorAll('#bytes i')].flatMap(i => i.textContent.split(' ')).map(hex => parseInt(hex, 16));
      const shown = [...document.querySelectorAll('#bytes .word')].map(word => [...word.querySelectorAll('b')].map(b => b.textContent).join(''));
      return [text('count'), mean.classList.contains('threw') ? /^It throws, .* This page skips the call/.test(mean.textContent) && null : mean.textContent, text('tidy') === 'An empty String' ? '' : text('tidy'),
        shown.join(' '), bytes.join() === [...new TextEncoder().encode(value)].join()];
    });
  }, texts.map(([value]) => value)), texts.map(([, count, mean, tidy]) => [count, mean, tidy, tidy, true]));

  // A line of the drawing for each sample. The last one is a second demo with the samples from the plugin test.
  const bars = await tab.run(async (samples, percents) => {
    const page = document.querySelector('#packages [data-bw-island=demo]'), other = page.cloneNode();
    const hex = bytes => [...bytes].map(b => b.toString(16).padStart(2, '0')).join('');
    const data = Int16Array.from(samples), props = page.dataset.bwProps;
    other.dataset.bwProps = props.slice(0, 32) + hex(new Uint8Array(Uint32Array.of(data.byteLength).buffer)) + hex(new Uint8Array(data.buffer));
    other.removeAttribute('data-bw-hydrated');
    document.body.append(other);
    await window.__bwBoot(other);
    const read = (demo, percent) => {
      const slider = demo.querySelector('input');
      slider.value = percent; slider.dispatchEvent(new Event('input', { bubbles: true }));
      return ['kept', 'limited'].flatMap(name => [...demo.querySelector('.' + name).getAttribute('d').matchAll(/M(\d+) 150V([\d.]+)/g)].map(([, x, y]) => ({ i: (x - 4) / 8, y: Number(y), red: name === 'limited' }))).sort((a, b) => a.i - b.i);
    };
    const pcm = props.slice(40).match(/..../g).map(two => new Int16Array(Uint8Array.of(parseInt(two.slice(0, 2), 16), parseInt(two.slice(2), 16)).buffer)[0]);
    return { pcm, page: Array.from({ length: 41 }, (_, i) => read(page, i * 5)), plugin: percents.map(percent => read(other, percent)) };
  }, [1000, -1000, 32767, -32768, 20000], known.G.map(([percent]) => percent));
  /** Is there one line for each sample, as tall as the sample is loud, and red if it is at the limit? */
  const draws = (lines, samples, red) => lines.length === samples.length && lines.every(({ i, y, red: is }) => {
    const tall = Math.max(1.5, Math.abs(samples[i]) * 142 / 32768);
    return Math.abs(y - (150 - (samples[i] < 0 ? -tall : tall))) < 0.11 && is === red(i);
  });
  expect(`${name}: the volume of 5 samples is the one from Kotlin`, bars.plugin.map((lines, i) => {
    const samples = known.G[i][1].split(',').map(Number);
    return draws(lines, samples, at => [32767, -32768].includes(samples[at]));
  }), known.G.map(() => true));
  expect(`${name}: red marks exactly the samples that passed the range, at 41 volumes`, bars.page.map((lines, i) => {
    const exact = bars.pcm.map(sample => Math.trunc(sample * i * 5 / 100));
    return draws(lines, exact.map(value => Math.min(32767, Math.max(-32768, value))), at => exact[at] > 32767 || exact[at] < -32768);
  }), Array(41).fill(true));
  expect(`${name}: no errors, and Blood took over the HTML from the build`, tab.problems, []);
}

/** The result is next to the slider, so a long one takes its room or makes the page wider than the screen. */
async function slider(width) {
  const tab = await visit({ width, touch: width < 600 });
  const sizes = await tab.run(async values => {
    await document.fonts.ready;
    const slider = document.querySelector('#celsius');
    return values.map(value => { slider.value = value; slider.dispatchEvent(new Event('input', { bubbles: true })); return [value, slider.offsetWidth, document.documentElement.scrollWidth]; });
  }, known.F.map(([celsius]) => celsius));
  const [, usual] = sizes[0], thumb = 44, steps = sizes.length - 1;
  expect(`At ${width} px: the slider is ${usual} px wide at ${sizes.length} temperatures, and the page fits`, sizes.filter(([, slider, page]) => slider !== usual || page !== width), []);
  expect(`At ${width} px: the slider has a pixel for each step beside its thumb`, usual >= thumb + steps, true);
}

async function withoutScript() {
  const tab = await visit({ script: false });
  await tab.call('Emulation.setScriptExecutionDisabled', { value: false });
  const state = await seen(tab);
  expect('Without script: every control is off', everyDemo(state, true), true);
  expect('Without script: the notes say what the controls need', state.map(demo => /when the page was built\. The (slider|field) needs JavaScript and WebAssembly\.$/.test(demo.note)), [true, true, true]);
  expect('Without script: the results from the build are there', await fromBuild(tab), BUILT);
  const generated = JSON.parse(load('plugin-bindings.json')).filter(({ library }) => library === 'words').map(({ text }) => text.replace(/^fun (.*\(\w+):.*/, '$1)'));
  expect('The text demo names the functions that Marrow generates', await tab.run(() => [...document.querySelectorAll('#text dt')].map(call => call.textContent).sort()), generated.sort());
}

async function broken(name, options) {
  const tab = await visit(options), state = await seen(tab);
  expect(`${name}: every control is off`, everyDemo(state, true), true);
  expect(`${name}: the notes say that Blood doesn’t run`, state.map(demo => /(isn’t|aren’t) running now, so the (slider|field) is off\. Reload the page to try again\.$/.test(demo.note)), [true, true, true]);
  expect(`${name}: the results from the build stay`, await fromBuild(tab), BUILT);
}
const block = pattern => call => call('Network.setBlockedURLs', { urls: [pattern] });

/** A volume far outside the slider overflows the sum in `apply_gain`, which is a real trap. */
async function trapped() {
  const tab = await visit();
  await tab.run(() => { const slider = document.querySelector('#gain'); slider.max = 1e9; slider.value = 1e9; slider.dispatchEvent(new Event('input', { bubbles: true })); });
  const state = await seen(tab);
  expect('After a trap: the browser reports it', tab.problems.map(problem => problem.split('\n')[0]), ['RuntimeError: unreachable']);
  expect('After a trap: every control is off', everyDemo(state, true), true);
  expect('After a trap: the notes say that Blood doesn’t run', state.map(demo => /(isn’t|aren’t) running now/.test(demo.note)), [true, true, true]);
  // The page speaks after 700 ms. Its own clock runs both timers in order, also on a busy computer.
  const heard = await tab.run(() => new Promise(done => setTimeout(() => done(document.querySelector('#status').textContent), 800)));
  expect('After a trap: a screen reader hears it', heard, state[2].note);
}

/** Only the module knows the results. With 33.0 in place of the 32.0 from temperature.blood, the page is one degree off. */
async function changedModule() {
  const body = readFileSync(new URL('wasm/demos.wasm', folder)), constant = value => Buffer.from([0x44, ...new Uint8Array(Float64Array.of(value).buffer)]);
  body.set(constant(33), body.indexOf(constant(32)));
  const tab = await visit({ changed: { 'wasm/demos.wasm': { body } } });
  await tab.run(() => document.querySelector('#celsius').focus());
  await tab.key('End');
  expect('With another number in the module: the page shows the result of that module', await tab.run(() => document.querySelector('#fahrenheit-out').value), '213.0');
}

function sameModule() {
  const wasm = readFileSync(new URL('wasm/demos.wasm', folder));
  expect('The script for files has the same module', readFileSync(new URL('wasm/demos.js', folder), 'utf8').match(/base64,([^']*)/)[1], wasm.toString('base64'));
  expect('The module imports nothing', WebAssembly.Module.imports(new WebAssembly.Module(wasm)), []);
}

const file = folder + 'index.html';
try {
  sameModule();
  await Promise.all([
    running('Hosted'),
    running('Hosted without the WebAssembly type', { changed: { 'wasm/demos.wasm': { type: 'application/octet-stream' } } }),
    running('Opened as a file', { url: file }),
    changedModule(),
    slider(768),
    slider(390),
    withoutScript(),
    broken('Without the module', { prepare: block('*demos.wasm') }),
    broken('Without blood-web', { prepare: block('*blood-web.js') }),
    broken('Without WebAssembly', { prepare: call => call('Page.addScriptToEvaluateOnNewDocument', { source: 'delete window.WebAssembly;' }) }),
    broken('As a file without the module', { url: file, prepare: block('*demos.js') }),
    trapped(),
  ]);
} finally { await browser.close(); }
const failed = results.filter(result => !result.ok).length;
console.log(results.map(result => result.line).join('\n') + `\n\n${results.length - failed} passed, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
