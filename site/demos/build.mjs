// Builds the demos: the Blood code of three samples in one WebAssembly module, which blood-web runs in index.html.
//   BLOOD_WASM_LD=<wasm-ld> node demos/build.mjs <blood-web checkout> <Marrow checkout> <blood 0.0.28>
// It writes wasm/demos.wasm, wasm/demos.js, js/blood-web.js and the HTML of the demos in index.html.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const [bloodWeb, marrow, blood] = process.argv.slice(2);
const site = fileURLToPath(new URL('..', import.meta.url));
const COMMIT = '6c5bf35a295272aa863b7b6f11ff21ebdbd56eaa', TREE = 'e16d2f843e50c419e31e6f644823aa3b2242ea1d';

/** The folder of each sample package and the functions that the demos call. */
const samples = {
  starter: ['samples/starter/blood', 'starter_celsius_to_fahrenheit'],
  words: ['marrow-plugin/src/test/resources/words', 'words_count', 'words_average', 'words_tidy'],
  audio_input: ['samples/audio/blood/audio_input', 'audio_input_count_samples'],
  audio_decoder: ['samples/audio/blood/audio_decoder', 'audio_decoder_decode_pcm16'],
  audio_player: ['samples/audio/blood/audio_player', 'audio_player_apply_gain'],
};

const root = mkdtempSync(join(tmpdir(), 'marrow-demos-')), web = join(root, 'blood-web'), workspace = join(root, 'workspace');
const run = (command, args, cwd = root) => execFileSync(command, args, { cwd, encoding: 'utf8' });

/** Copies blood-web, and stops if a file differs from the pinned commit. */
function copyBloodWeb() {
  cpSync(bloodWeb, web, { recursive: true, filter: from => !['.git', 'target'].includes(basename(from)) });
  const git = (...args) => run('git', ['-c', 'core.excludesFile=', '-c', 'core.autocrlf=false', ...args], web).trim();
  git('init', '--quiet');
  git('add', '--all', '--force');
  const tree = git('write-tree');
  if (tree !== TREE) throw Error(`${bloodWeb} has the tree ${tree}. Commit ${COMMIT} has ${TREE}.`);
  // The other packages of blood-web are in subfolders of this one. The demos don't use them.
  const from = join(web, 'pkg/web');
  cpSync(from, join(workspace, 'web'), { recursive: true, filter: path => path === from || !existsSync(join(path, 'package.blood')) });
}

/**
 * Copies a sample without the @export attribute of the functions that the demos call. Blood lets only a test or another
 * export call an exported function, and the demos are neither. Nothing else in the file changes.
 */
function copySample(name, [folder, ...symbols]) {
  const to = join(workspace, name);
  cpSync(join(marrow, folder), to, { recursive: true });
  const [file, ...more] = readdirSync(to).filter(path => path.endsWith('.blood') && path !== 'package.blood');
  if (more.length) throw Error(`${folder} has more than one source file`);
  let code = readFileSync(join(to, file), 'utf8');
  for (const symbol of symbols) {
    const parts = code.split(`@export("${symbol}")`);
    if (parts.length !== 2) throw Error(`${folder}/${file} must export ${symbol} once`);
    code = parts[0] + parts[1].trimStart();
  }
  writeFileSync(join(to, file), code);
}

function copyDemos() {
  cpSync(join(site, 'demos'), join(workspace, 'demos'), { recursive: true, filter: from => !/\.(mjs|txt|lock)$/.test(from) });
  cpSync(join(site, 'demos/package.lock'), join(workspace, 'package.lock'));
  const members = ['web', ...Object.keys(samples), 'demos'].map(name => `"${name}"`).join(', ');
  writeFileSync(join(workspace, 'workspace.blood'), `Workspace {\n    toolchain: "0.0.28"\n    members: [${members}]\n}\n`);
}

function put(path, content) {
  mkdirSync(join(site, path, '..'), { recursive: true });
  writeFileSync(join(site, path), content);
  console.log(createHash('sha256').update(content).digest('hex'), path, Buffer.byteLength(content), 'bytes');
}

/** Puts each demo between its two comments in index.html. */
function place(demos) {
  const page = join(site, 'index.html');
  let html = readFileSync(page, 'utf8');
  for (const [name, demo] of Object.entries(demos)) {
    const mark = new RegExp(`(<!-- ${name}: written by demos/build.mjs -->\\s*)[^]*?(\\s*<!-- /${name} -->)`);
    if (!mark.test(html)) throw Error(`index.html has no comments for ${name}`);
    html = html.replace(mark, (_, before, after) => before + demo.replaceAll('></path>', '/>') + after);
  }
  writeFileSync(page, html);
}

try {
  copyBloodWeb();
  for (const [name, sample] of Object.entries(samples)) copySample(name, sample);
  copyDemos();
  run(blood, ['build', 'demos.bw_call', '-o', join(root, 'demos.wasm'), '--emit', 'cdylib', '--target', 'wasm32-unknown-unknown', '--opt', 'z', '--lto', 'full'], workspace);
  const [temperature, text, volume] = run(blood, ['run', 'demos.page.main'], workspace).trim().split('\n');
  const wasm = readFileSync(join(root, 'demos.wasm'));
  // A page that is opened as a file can't load a JavaScript module, so the runtime becomes a plain script.
  const [runtime, exported] = readFileSync(join(web, 'js/blood-boot-prod.min.js'), 'utf8').split(/export(?=\{[^}]*\};\s*$)/);
  if (!exported) throw Error('The blood-web runtime has no export statement at its end');

  put('wasm/demos.wasm', wasm);
  put('wasm/demos.js', `// demos.wasm for a page that is opened as a file, which can't fetch it. Written by demos/build.mjs.\nglobalThis.MarrowDemos = 'data:application/wasm;base64,${wasm.toString('base64')}';\n`);
  put('js/blood-web.js', `// blood-web ${COMMIT}, js/blood-boot-prod.min.js. MIT license, see demos/LICENSES.txt. Written by demos/build.mjs.\n(() => {\n${runtime}\n})();\n`);
  place({ temperature, text, volume });
} finally { rmSync(root, { recursive: true, force: true }); }
