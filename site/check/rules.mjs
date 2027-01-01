// Compares #types and #traps, as a visitor sees them, with the recorded output of the real plugin. demos.mjs does this for the demos.
// CHROME_PATH=<browser> node check/rules.mjs
// plugin-bindings.json and plugin-output.txt come from a build with dev.staticvar.marrow 0.0.28-0.3.0.
import { readFileSync } from 'node:fs';
import { open } from './browser.mjs';

const load = name => readFileSync(new URL(name, import.meta.url), 'utf8');
let passed = 0;
const failed = [];
function same(what, actual, expected) {
  if (actual === expected) passed++;
  else failed.push(`${what}\n  site:   ${actual}\n  plugin: ${expected}`);
}

const browser = await open();
try {
  const tab = await browser.tab({ width: 1440, height: 900 });
  /** Picks a radio button and reads the parts that the page then shows. */
  async function pick(value, parts) {
    await tab.click(`label:has([value=${value}])`);
    return tab.run(parts => [...document.querySelectorAll(parts)].filter(part => part.checkVisibility()).map(part => part.innerText.trim()), parts);
  }

  const bindings = JSON.parse(load('plugin-bindings.json')), code = '.types :is(.file, .result) pre';
  for (const [example, library] of [['numbers', 'starter'], ['arrays', 'audio_decoder'], ['text', 'words']]) {
    // The generated code has an underscore before each imported type. The recording has the types without it.
    const [blood, object, ...more] = (await pick(example, code)).map(text => text.replaceAll(/\b_(?=[A-Z])/g, ''));
    const functions = bindings.filter(real => real.library === library), real = functions.find(({ source }) => source.includes(blood.match(/@export\(.*?\)/)[0]));
    const name = more.join('\n').match(/objectName = "(.*)"/)?.[1] ?? real.object;
    same(`${example}: the Blood function`, blood.match(/@export[^{]*/)[0].trim(), real.source.replace(/^namespace .*\n/, '').trim());
    same(`${example}: the Kotlin object`, object, `internal expect object ${name} {\n${functions.map(({ signature }) => `    ${signature}\n`).join('')}}`);
    if (real.text) same(`${example}: the function for text`, more[0].split('\n')[0], `internal ${real.text.replace(real.object, name)} {`);
    same(`${example}: the line in the C header`, more.at(-1), real.declaration);
  }
  // The words that MarrowPluginTest expects from the plugin.
  const [, refused] = await pick('unsupported', code);
  same('f16', refused.split('\n')[1].trim(), `probe_half: Marrow does not support the result 'blood_f16'. Add exclude("probe_half")`);

  const traps = Object.fromEntries(load('plugin-output.txt').split('\n').filter(line => line.startsWith('T|')).map(line => line.split('|').slice(1)));
  // The recorded division by zero is in another function of the same package.
  for (const [trap, number] of [['zero', 2], ['overflow', 1], ['bounds', 4], ['assert', 9]]) {
    const [message] = await pick(trap, '.traps .message');
    same(trap, message.split('\n').at(-1), traps[number].replace('probe_shadow', 'probe_divide_i64'));
  }
} finally { await browser.close(); }

console.log(`${passed} checks passed, ${failed.length} failed`);
if (failed.length) { console.log(failed.join('\n')); process.exitCode = 1; }
