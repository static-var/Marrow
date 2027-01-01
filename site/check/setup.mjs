// Builds the code that index.html shows, with the real plugin, in a temporary directory.
//   node check/setup.mjs <Maven repository with the plugin> <Marrow samples>
// 1. The six setup files, as a visitor copies them.
// 2. The shorter code of the first example and of Playback.kt, next to the Blood packages of the audio sample.
import { execFile } from 'node:child_process';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { promisify } from 'node:util';

const [repository, samples] = process.argv.slice(2);
const page = readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const plain = html => html.replace(/<[^>]+>/g, '').replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&');
const root = mkdtempSync(join(tmpdir(), 'marrow-setup-'));
const put = (path, text) => { mkdirSync(dirname(join(root, path)), { recursive: true }); writeFileSync(join(root, path), text + '\n'); };

const files = [...page.matchAll(/data-path="([^"]+)">[\s\S]*?<code>([\s\S]*?)<\/code>/g)].map(m => [m[1], plain(m[2])]);
for (const [path, text] of files) put('files/' + path, text);

const shown = name => plain(page.match(new RegExp(`<figcaption>${name}[^<]*</figcaption>\\s*<pre[^>]*><code>([\\s\\S]*?)</code>`))[1]);
for (const [path, text] of files.filter(([path]) => /gradle|Test/.test(path))) put('short/' + path, text);
put('short/build.gradle.kts', files.find(([path]) => path === 'build.gradle.kts')[1].replace(/\s*library = .*/, ''));
put('short/blood/starter/package.blood', files.find(([path]) => path.endsWith('package.blood'))[1]);
put('short/blood/starter/temperature.blood', 'namespace starter\n\n' + shown('temperature.blood'));
put('short/src/commonMain/kotlin/Temperature.kt', 'package com.example.starter\n\n' + shown('Temperature.kt'));
put('short/src/commonMain/kotlin/Playback.kt', 'package com.example.starter\n\n' + shown('Playback.kt'));
cpSync(join(samples, 'audio/blood'), join(root, 'short/blood'), { recursive: true });
put('short/src/commonTest/kotlin/PlaybackTest.kt', readFileSync(join(samples, 'audio/src/commonTest/kotlin/PlaybackTest.kt'), 'utf8').replace('com.example.audio', 'com.example.starter'));

// The page uses the Gradle Plugin Portal. This check uses the build in the repository.
put('plugin.init.gradle.kts', `beforeSettings { pluginManagement.repositories { maven(url = uri("${repository}")); mavenCentral(); gradlePluginPortal() } }`);
const build = async name => {
  const { stdout } = await promisify(execFile)('build-brief', ['gradle', 'jvmTest', '-I', join(root, 'plugin.init.gradle.kts')], { cwd: join(root, name) });
  return `${name}: ${stdout.match(/BUILD \w+/)[0]}, ${stdout.match(/Tests: .*/)[0]}`;
};
try { console.log((await Promise.all(['files', 'short'].map(build))).join('\n')); }
catch (error) { console.log(error.stdout || error); process.exitCode = 1; }
finally { rmSync(root, { recursive: true, force: true }); }
