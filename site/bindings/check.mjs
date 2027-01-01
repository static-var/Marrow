// Compares #types and #traps with real results, because the page itself runs nothing.
//   node bindings/check.mjs <Marrow checkout>
// It builds the committed samples and the projects of the plugin tests in a temporary directory. The checkout does not change.
// Needs an Apple silicon Mac, the Android SDK, and the plugin in marrow-plugin/build/repository of the checkout.
import { execFile, execFileSync } from 'node:child_process';
import { appendFileSync, cpSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, join, resolve } from 'node:path';

const checkout = resolve(process.argv[2]), root = mkdtempSync(join(tmpdir(), 'marrow-bindings-'));
const git = (...command) => execFileSync('git', ['-C', checkout, ...command], { maxBuffer: 2 ** 28 });
const read = path => readFileSync(join(root, path), 'utf8');
const page = readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const plain = html => html.replace(/<[^>]+>/g, '').replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&');
const block = (tag, name) => page.match(new RegExp(`<${tag}[^>]*class="${name}">[\\s\\S]*?</${tag}>`))[0];
const codes = html => [...html.matchAll(/<code>([\s\S]*?)<\/code>/g)].map(match => plain(match[1]));
const results = [];
const expect = (what, ok) => results.push(`${ok ? 'pass' : 'FAIL'}  ${what}`);

// ---------- real builds

const resources = 'marrow-plugin/src/test/resources', pluginTest = 'marrow-plugin/src/test/kotlin/dev/staticvar/marrow/MarrowPluginTest.kt';
const gradle = (...command) => new Promise(done => execFile('./gradlew', command, { cwd: root, maxBuffer: 2 ** 28 }, (error, out, problems) => done({ ok: !error, output: out + problems })));
async function build(...command) {
  const { ok, output } = await gradle(...command);
  if (!ok) throw Error(`${command.join(' ')} failed\n${output}`);
}
function project(name, version, ...files) {
  for (const [from, to = ''] of files) cpSync(join(root, resources, from), join(root, name, to), { recursive: true });
  for (const script of ['build.gradle.kts', 'settings.gradle.kts'].map(file => `${name}/${file}`))
    writeFileSync(join(root, script), read(script).replace('MARROW_VERSION', version).replace('MARROW_REPOSITORY', join(checkout, 'marrow-plugin/build/repository')));
}
const report = (name, task) => { const folder = `${name}/build/test-results/${task}`; return read(`${folder}/${readdirSync(join(root, folder)).find(file => file.endsWith('ProbeTest.xml'))}`); };

try {
  execFileSync('tar', ['-x', '-C', root], { input: git('archive', 'HEAD') });
  const version = read('samples/starter/build.gradle.kts').match(/marrow"\) version "([^"]+)"/)[1];
  // The plugin test adds this function to the probe package and expects the build to stop.
  const unsupported = JSON.parse(read(pluginTest).match(/appendText\((".*probe_half.*")\)/)[1]);
  project('stops', version, ['consumer'], ['probe', 'blood']);
  appendFileSync(join(root, 'stops/blood/probe.blood'), unsupported);
  for (const name of ['jvm', 'macos']) {
    const test = `${name}/src/commonTest/kotlin/ProbeTest.kt`;
    project(name, version, ['types'], ['probe', 'blood'], ...['settings.gradle.kts', 'gradle.properties'].map(file => [`consumer/${file}`, file]), ['smoke/src/commonTest/kotlin/ProbeTest.kt', 'src/commonTest/kotlin/ProbeTest.kt']);
    // The assertions stay the same. The test also prints the exception that each one checks.
    writeFileSync(join(root, test), read(test).replace('{ call() }.message', '{ call() }.also { println("RECORDED $it") }.message'));
  }
  const [stopped] = await Promise.all([
    gradle('-p', 'stops', 'jvmJar'),
    build('-p', 'samples/starter', 'generateMarrowBindings', `-Pmarrow.repository=${checkout}/marrow-plugin/build/repository`),
    build(':samples:words:generateMarrowBindings').then(() => build('-p', 'samples/audio', 'generateMarrowBindings')),
  ]);
  await Promise.all([build('-p', 'jvm', 'jvmTest'), build('-p', 'macos', 'macosArm64Test')]);

  // ---------- #types

  const sample = (name, source, file, folder = `samples/${name}/build/marrow`) => ({
    source, script: `samples/${name}/build.gradle.kts`, kotlin: `${folder}/generated/common/${file}`,
    header: `${folder}/blood/macos-arm64-cdylib/${name === 'audio' ? 'audio_decoder' : name}.h`,
  });
  const examples = {
    numbers: sample('starter', 'samples/starter/blood/temperature.blood', 'com/example/starter/Starter.kt'),
    arrays: sample('audio', 'samples/audio/blood/audio_decoder/decoder.blood', 'com/example/audio/AudioDecoder.kt', 'samples/audio/build/marrow/audio_decoder'),
    text: sample('words', `${resources}/words/words.blood`, 'dev/staticvar/marrow/samples/words/Bindings.kt'),
    unsupported: { source: 'stops/blood/probe.blood' },
  };
  for (const [name, { source, script, kotlin, header }] of Object.entries(examples)) {
    const figure = block('figure', `file blood for-${name}`), [blood] = codes(figure), whole = figure.includes('>Copy file<');
    expect(`${name}: the Blood code is ${whole ? 'all of' : 'in'} ${source}`, whole ? read(source) === blood + '\n' : read(source).includes(`\n${blood}\n`));
    const result = block('div', `result for-${name}`);
    let heading = '';
    for (const [, title, shown] of result.matchAll(/<h3>(.*)<\/h3>|<pre[^>]*>([\s\S]*?)<\/pre>/g)) {
      if (title) { heading = title; continue; }
      const text = plain(shown), first = text.split('\n')[0];
      if (heading === `Marrow generates this in ${basename(kotlin ?? '')}`) expect(`${name}: Marrow generated "${first}"`, `${read(kotlin)}\n`.includes(`\n${text}\n`));
      else if (heading === 'From this line in the C header') expect(`${name}: Blood wrote "${first}"`, read(header).split('\n').includes(text));
      else if (heading === 'With these settings in the marrow block') expect(`${name}: the sample has these settings`, text.split('\n').every(line => read(script).includes(`\n    ${line}\n`)));
      else expect(`${name}: the build stops with "${first}"`, heading === 'The build stops' && !stopped.ok && stopped.output.includes(`\n${text}\n`));
    }
    for (const [, alias, type] of result.matchAll(/<code>(_\w+)<\/code> is an import alias for <code>([\w.]+)<\/code>/g)) expect(`${name}: ${alias} is ${type}`, read(kotlin).includes(`\nimport ${type} as ${alias}\n`));
  }

  // The probe package passes every type alone to every_scalar, and a slice of it to a function that the test names after the Kotlin type.
  const generated = read('jvm/build/marrow/generated/common/probe/Probe.kt'), names = read('jvm/build.gradle.kts');
  const parameters = (code, name) => Object.fromEntries([...code.match(new RegExp(`fu?n ${name}\\(([^)]*)`))[1].matchAll(/(\w+): _?(\w+)/g)].map(([, parameter, type]) => [parameter, type]));
  const inBlood = Object.entries(parameters(read(`${resources}/probe/probe.blood`), 'every_scalar')), inKotlin = parameters(generated, 'everyScalar');
  const table = [...page.matchAll(/<th scope="row"><code>(\w+)<\/code><\/th><td><code>(\w+)<\/code><\/td><td>(?:<code>)?([\w ]+)/g)];
  expect('The table has every type', table.map(row => row[1]).sort().join() === [...new Set(inBlood.map(([, type]) => type))].sort().join());
  for (const [, type, one, many] of table) {
    expect(`${type} is ${one}`, inBlood.every(([name, blood]) => blood !== type || inKotlin[name] === one));
    if (many === 'Not supported') expect(`A slice of ${type} is not supported`, !generated.includes(`_${one}Array`));
    else expect(`A slice of ${type} is ${many}`, names.includes(`"${type}" to "${one}"`) && generated.includes(`fun halve${one}(values: _${many}, `));
  }
  const [blood, marrow] = version.split('-');
  expect(`The page names Marrow ${marrow} and Blood ${blood}`, page.includes(`from a build with Marrow ${marrow} and Blood ${blood}.`));

  // ---------- #traps

  const [, commit, path, from, to] = page.match(/Marrow\/blob\/(\w+)\/(\S+)#L(\d+)-L(\d+)/);
  const test = git('show', `${commit}:${path}`).toString().split('\n').slice(from - 1, to).join('\n');
  expect('The link shows one whole test, which this check ran', /^ {4}@Test [\s\S]*\n {4}\}$/.test(test) && !test.slice(5).includes('@Test') && read(path).includes(test));
  for (const name of ['zero', 'overflow', 'bounds', 'assert']) {
    const trap = block('div', `trap for-${name}`), [cause, call] = codes(trap), values = call.split('\n'), last = values.pop();
    const exception = plain(trap.match(/<b>.*(?=<\/p>)/)[0]), message = exception.replace('ArithmeticException: ', ''), symbol = message.match(/\w+$/)[0];
    expect(`${name}: the test calls ${last} and expects this message`, test.includes(`assertEquals("${message}", trap { ${last} })`) && values.every(value => test.includes(`\n        ${value}\n`)));
    expect(`${name}: ${symbol} contains "${cause}"`, read(`${resources}/probe/probe.blood`).split('@export(').find(part => part.startsWith(`"${symbol}"`)).includes(cause));
    expect(`${name}: the JVM and macOS threw ${exception}`, report('jvm', 'jvmTest').includes(`RECORDED java.lang.${exception}\n`) && report('macos', 'macosArm64Test').includes(`RECORDED kotlin.${exception}\n`));
  }
} finally { rmSync(root, { recursive: true, force: true }); }
const failed = results.filter(line => line.startsWith('FAIL')).length;
console.log(`${results.join('\n')}\n\n${results.length - failed} passed, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
