// Uses the site as a visitor does, with pointer, keyboard, touch, reduced motion and no script.
// CHROME_PATH=<browser> node check/behavior.mjs
import { open } from './browser.mjs';

/** The links to the docs in the menu and the footer of each page. The docs have only their own entry in the menu. */
const pages = {
  'index.html': 'Docs docs/index.html,Marrow docs docs/index.html',
  'reference.html': 'Docs docs/index.html,Marrow docs docs/index.html',
  'docs/index.html': 'Docs index.html',
};
/** Every Kotlin target that Marrow supports, as a build script adds it. */
const targets = ['jvm()', 'macosArm64()', 'iosArm64()', 'iosSimulatorArm64()', 'android { }', 'linuxX64()', 'linuxArm64()', 'js { }', 'wasmJs { }'];
const browser = await open();
browser.grant();
const results = [];
const expect = (what, actual, wanted) => {
  const ok = wanted instanceof RegExp ? wanted.test(actual) : typeof wanted === 'function' ? wanted(actual) : Object.is(actual, wanted);
  results.push({ ok, line: `${ok ? 'pass' : 'FAIL'}  ${what}${ok ? '' : `\n        got ${JSON.stringify(actual)}`}` });
};
const text = (tab, selector) => tab.run(s => document.querySelector(s).innerText.trim(), selector);
const focus = (tab, selector) => tab.run(s => { const e = document.querySelector(s); e.scrollIntoView({ block: 'center', behavior: 'instant' }); e.focus(); }, selector);
/** Replaces the text of a field, one letter at a time. */
async function type(tab, selector, value) {
  await focus(tab, selector);
  await tab.run(() => document.activeElement.select());
  for (const letter of value) await tab.call('Input.insertText', { text: letter });
}
const clean = (what, tab) => expect(`${what}: no errors, missing files or outside requests`, tab.problems.join('; '), '');
async function thumbs(at, tab) {
  const small = await tab.run(() => [...document.querySelectorAll('a, button, input, textarea, summary')].filter(e => {
    if (e.closest('.skip, p, dd, .list, .hidden')) return false;
    const target = e.closest('label') ?? e, box = target.getBoundingClientRect();
    return box.width && (box.height < 40 || box.width < 40);
  }).map(e => `${e.tagName} ${e.value || e.textContent.trim()} ${Math.round((e.closest('label') ?? e).getBoundingClientRect().height)}`));
  expect(at + 'every control is large enough for a thumb', small.join('; '), '');
}

/** Picks every radio button. Each one must show its own parts of the section, and hide the parts of the others. */
async function choices(how, tab, pick) {
  for (const [name, parts] of [['target', 1], ['example', 2], ['trap', 1], ['file', 1]]) {
    const values = await tab.run(name => [...document.querySelectorAll(`[name=${name}]`)].map(radio => radio.value), name), shown = [];
    await focus(tab, `[name=${name}]:checked`);
    for (const value of values) {
      await pick(value);
      shown.push(await tab.run(() => {
        const { activeElement: radio } = document, parts = [...radio.closest('section').querySelectorAll('[class*=for-]')];
        return [radio.value, ...parts.filter(part => part.checkVisibility()).map(part => part.className.match(/for-\S+/)[0])].join(' ');
      }));
    }
    expect(`${how}, each ${name} shows its own part of the page`, shown.sort().join(), values.map(value => value + ` for-${value}`.repeat(parts)).sort().join());
  }
}

async function demos() {
  const tab = await browser.tab({ width: 1440, height: 900 });
  await focus(tab, '#celsius');
  await tab.key('End');
  expect('End on the thermometer gives 212.0 degrees', await tab.run(() => document.querySelector('#fahrenheit-out').value), '212.0');
  await tab.key('Home');
  expect('Home gives −40.0 degrees', await tab.run(() => document.querySelector('#fahrenheit-out').value), '−40.0');
  expect('The slider tells a screen reader both values', await tab.run(() => document.querySelector('#celsius').getAttribute('aria-valuetext')), '−40 degrees Celsius is −40.0 degrees Fahrenheit');

  await tab.click('#celsius');
  expect('A click in the middle gives 86.0 degrees', await tab.run(() => document.querySelector('#fahrenheit-out').value), '86.0');

  await choices('With the arrow keys', tab, () => tab.key('ArrowRight'));
  await tab.click('label:has([value=android])');
  expect('Android shows its NDK', await text(tab, '.details .for-android'), /NDK 30\.0\.16248370/);

  expect('The sample text has 6 words', await text(tab, '#words-count'), '6');
  await type(tab, '#words', '   ');
  expect('Text without words throws', await text(tab, '#words-average'), /It throws, because there are no words/);
  // The page speaks after 700 ms. Its own clock runs both timers in order, also on a busy computer.
  const heard = await tab.run(() => new Promise(done => setTimeout(() => done(document.querySelector('#status').textContent), 800)));
  expect('A screen reader hears one short line', heard, 'No words. The average throws.');
  await type(tab, '#words', 'a bbb');
  expect('Then the next call works', await text(tab, '#words-average') + await text(tab, '#words-tidy'), '2a bbb');

  await focus(tab, '#gain');
  for (let step = 0; step < 10; step++) await tab.key('ArrowLeft');
  expect('Full volume fits the range', await text(tab, '#gain-out') + ' ' + await text(tab, '#wave-state'), '100% Every sample fits in the 16-bit range.');
  await tab.key('End');
  expect('Double volume reaches the limit', await tab.run(() => document.querySelector('#wave .limited').getAttribute('d').length > 0), true);

  const files = ['numbers', 'arrays', 'text', 'unsupported', 'settings', 'build-file', 'package', 'function', 'api', 'test'], copied = [];
  for (const file of files) {
    await tab.click(`label:has([value=${file}])`);
    await tab.click(`.file.for-${file} .copy`);
    await tab.wait(80);
    if (await tab.run(async file => await navigator.clipboard.readText() === document.querySelector(`.file.for-${file} code`).innerText + '\n', file)) copied.push(file);
  }
  expect('Each example and each setup file has a button that copies the visible code', copied.join(), files.join());
  await tab.click('.command .copy');
  await tab.wait(80);
  expect('Copy command copies only the command', await tab.run(() => navigator.clipboard.readText()), './gradlew jvmTest');
  expect('The copy is announced', await tab.run(() => document.querySelector('#status').textContent), 'Copied the command.');
  clean('Demos', tab);
}

async function scrolling() {
  const tab = await browser.tab({ width: 1440, height: 900 });
  await tab.wait(2300);
  const openness = selector => tab.run(s => Number(getComputedStyle(document.querySelector(s)).getPropertyValue('--open')), selector);
  expect('The bone is open after the entrance', await openness('[data-bone=hero]'), 1);
  await tab.run(() => { document.documentElement.style.scrollBehavior = 'auto'; scrollTo(0, 500); });
  await tab.wait(120);
  expect('It closes while the opening scrolls away', await openness('[data-bone=hero]'), v => v > 0.2 && v < 0.8);
  await tab.run(() => scrollTo(0, 0));
  await tab.wait(120);
  expect('It opens again on the way back', await openness('[data-bone=hero]'), 1);
  for (const [i, layer] of ['core', 'lattice', 'ring', 'all'].entries()) {
    await tab.run(i => document.querySelectorAll('.layers > li')[i].scrollIntoView({ block: 'center', behavior: 'instant' }), i);
    await tab.wait(160);
    expect(`Step ${i + 1} lights the ${layer}`, await tab.run(() => document.querySelector('#build').dataset.layer), layer);
  }
  await tab.run(() => document.querySelector('.next').scrollIntoView({ block: 'end', behavior: 'instant' }));
  await tab.wait(160);
  expect('The bone at the end is whole', await openness('[data-bone=close]'), 0);
  clean('Scrolling', tab);
}

async function calm() {
  const tab = await browser.tab({ width: 1440, height: 900, calm: true });
  await tab.wait(150);
  expect('Reduced motion shows the open bone at once', await tab.run(() => getComputedStyle(document.querySelector('[data-bone=hero]')).getPropertyValue('--open')), '1');
  expect('Reduced motion has no running transitions', await tab.run(() => document.getAnimations().length), 0);
  clean('Reduced motion', tab);
}

async function plain() {
  const tab = await browser.tab({ width: 1440, height: 900, script: false });
  await choices('Without script', tab, value => tab.click(`label:has([value=${value}])`));
  clean('Without script', tab);
}

async function phone(width, height) {
  const tab = await browser.tab({ width, height, touch: true, scale: 2 }), at = `At ${width} px: `;
  await tab.wait(300);
  await focus(tab, '.ts-fold');
  await tab.key('Enter');
  await tab.wait(300);
  expect(at + 'the phone menu opens with its links', await tab.run(() => [...document.querySelectorAll('.ts-routes:popover-open a')].map(a => `${a.textContent} ${a.getAttribute('href')}`).join()), 'How it works #build,Targets #targets,Types #types,Limits #limits,Docs docs/index.html,Reference reference.html');
  await tab.key('Escape');
  await tab.wait(100);
  expect(at + 'Escape closes it and returns the focus', await tab.run(() => !document.querySelector(':popover-open') && document.activeElement.className), 'ts-fold');
  await tab.run(() => document.querySelector('#targets').scrollIntoView({ behavior: 'instant' }));
  await tab.click('label:has([value=android])');
  await tab.wait(900);
  expect(at + 'a picked slice brings its facts onto the phone screen', await tab.run(() => {
    const facts = document.querySelector('.for-android').getBoundingClientRect(), slice = document.querySelector('[value=android]').getBoundingClientRect();
    return slice.top > 0 && facts.top > 0 && facts.bottom < innerHeight;
  }), true);
  await thumbs(at, tab);
  clean(`Phone of ${width} px`, tab);
}

/** Two slices have two targets each, so the facts of the seven slices must name all nine. */
async function slices() {
  const tab = await browser.tab({ width: 390, height: 844, touch: true, scale: 2, calm: true }), named = [], off = [];
  for (const value of await tab.run(() => [...document.querySelectorAll('[name=target]')].map(radio => radio.value))) {
    await tab.click(`label:has([value=${value}])`);
    const { calls, fits } = await tab.run(() => {
      const facts = [...document.querySelectorAll('.details > dl')].find(list => list.checkVisibility()), { top, bottom } = facts.getBoundingClientRect();
      return { calls: [...facts.querySelectorAll(':scope > :first-child code')].map(code => code.textContent), fits: document.querySelector('[name=target]:checked').getBoundingClientRect().top > 0 && top > 0 && bottom < innerHeight };
    });
    named.push(...calls);
    if (!fits) off.push(value);
  }
  expect('At 390 px: the slices name every target once', named.sort().join(), [...targets].sort().join());
  expect('At 390 px: each picked slice and its facts are on the screen together', off.join(), '');
  clean('Slices on a phone', tab);
}

/** Taps an element where it is. `tab.click` scrolls the page first. */
async function tap(tab, selector) {
  const at = await tab.run(s => { const { x, y, width, height } = document.querySelector(s).getBoundingClientRect(); return { x: x + width / 2, y: y + height / 2 }; }, selector);
  await tab.call('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [at] });
  await tab.call('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
}

/** The links in the contents that show in full. */
const seen = tab => tab.run(() => [...document.querySelectorAll('.contents a')].filter(link => {
  const { x, y, width, height } = link.getBoundingClientRect();
  return [y + 1, y + height - 1].every(y => link.contains(document.elementFromPoint(x + width / 2, y)));
}).map(link => link.textContent));

/** The links in the contents that are hidden or have a contrast below 4.5. It paints the colors behind a link on top of each other, then the color of its text. */
const pale = tab => tab.run(() => {
  const paint = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
  const light = color => {
    paint.fillStyle = color;
    paint.fillRect(0, 0, 1, 1);
    const [r, g, b] = [...paint.getImageData(0, 0, 1, 1).data].map(part => (part /= 255) <= 0.04045 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4);
    return 0.2126 * r + 0.7152 * g + 0.0722 * b + 0.05;
  };
  return [...document.querySelectorAll('.contents a')].flatMap(link => {
    const behind = [];
    for (let e = link; e; e = e.parentElement) behind.unshift(getComputedStyle(e).backgroundColor);
    const ground = ['white', ...behind].map(light).at(-1), ink = light(getComputedStyle(link).color), contrast = Math.max(ground, ink) / Math.min(ground, ink);
    return contrast >= 4.5 && link.checkVisibility() ? [] : [`${link.textContent} ${contrast.toFixed(2)}`];
  }).join('; ');
});

/** On a phone, the contents of the docs open from a bar. The list is longer than the screen. */
async function contents() {
  const screen = { width: 390, height: 844, touch: true, scale: 2, path: 'docs/index.html' }, at = 'Docs at 390 px: ';
  const noScript = await browser.tab({ ...screen, script: false });
  expect(at + 'without script, every link in the contents is readable', await pale(noScript), '');
  clean('Docs without script', noScript);

  const tab = await browser.tab(screen);
  /** Scrolls the page, and waits until it has marked its place in the contents. */
  const scroll = top => tab.run(top => new Promise(done => { scrollTo({ top, behavior: 'instant' }); requestAnimationFrame(() => requestAnimationFrame(done)); }), top);
  const toggle = async () => { await tap(tab, '.contents summary'); await tab.wait(300); };
  await scroll(1e6);
  await toggle();
  expect(at + 'at the end of the page, the contents open at their last link', (await seen(tab)).at(-1), 'More guides and samples');
  expect(at + 'every link in the open contents is readable', await pale(tab), '');
  await toggle();
  await scroll(0);
  await toggle();
  expect(at + 'back at the top, the contents open at their first link', (await seen(tab))[0], 'Quick start');
  await thumbs(at, tab);
  await tab.key('Tab');
  await tab.key('Escape');
  expect(at + 'Escape closes the contents and returns the focus', await tab.run(() => !document.querySelector('.contents details').open && document.activeElement.tagName), 'SUMMARY');
  clean('Docs on a phone', tab);
}

/** Here the page writes to a list instead of a clipboard, so the clipboard of this computer stays as it is. */
async function copying() {
  const source = `window.check = { copied: [], heard: [] };
    navigator.clipboard.writeText = async text => { check.copied.push(text); };
    document.execCommand = () => false;`;
  const tab = await browser.tab({ width: 1440, height: 900, path: 'docs/index.html', prepare: call => call('Page.addScriptToEvaluateOnNewDocument', { source }) });
  const samples = await tab.run(() => {
    const status = document.querySelector('#status');
    new MutationObserver(() => { if (status.textContent) check.heard.push(status.textContent); }).observe(status, { childList: true });
    return [...document.querySelectorAll('.copy')].map((button, i) => {
      button.dataset.check = i;
      return { name: button.ariaLabel, code: button.closest('.file, .command').querySelector('code').innerText };
    });
  });
  for (const i of samples.keys()) await tab.click(`[data-check="${i}"]`);
  const { copied, heard } = await tab.run(() => check);
  expect('Each copy button in the docs copies the visible code beside it', { buttons: samples.length, wrong: samples.filter(({ code }, i) => copied[i] !== code).map(({ name }) => name) }, ({ buttons, wrong }) => buttons > 0 && !wrong.length);
  expect('Each copy in the docs is announced with its name', heard.join(' '), samples.map(({ name }) => name.replace('Copy', 'Copied') + '.').join(' '));
  await tab.run(() => { navigator.clipboard.writeText = () => Promise.reject(Error('The browser refuses')); });
  await tab.click('[data-check="0"]');
  expect('If the browser refuses the clipboard, the docs select the code and say so', await tab.run(code => [getSelection().toString().trim() === code.trim(), document.querySelector('[data-check="0"]').textContent, check.heard.at(-1)].join(), samples[0].code), /^true,.*⌘C,.*is selected/);

  /**
   * Copies a sample, then another one half a second later. Reads both buttons and the status just before and just after the second copy is 4 seconds old.
   * The page keeps the time, so its timers run in order, also on a busy computer.
   */
  const copyTwo = answer => tab.run(async answer => {
    const [first, second] = document.querySelectorAll('.copy'), wait = ms => new Promise(done => setTimeout(done, ms));
    const state = () => [first, second, document.querySelector('#status')].map(e => e.textContent).join();
    navigator.clipboard.writeText = () => Promise.resolve();
    first.click();
    await wait(500);
    navigator.clipboard.writeText = () => Promise[answer]();
    second.click();
    await wait(3900);
    const before = state();
    await wait(200);
    return `${before} then ${state()}`;
  }, answer);
  expect('The docs announce the last copy for 4 seconds, while each button resets on its own', await copyTwo('resolve'), `Copy,Copied,${samples[1].name.replace('Copy', 'Copied')}. then Copy,Copy,`);
  expect('The docs also announce a refused copy for 4 seconds', await copyTwo('reject'), /^Copy,Press.*⌘C,.*is selected\. then Copy,Copy,$/);
  clean('Copies in the docs', tab);
}

async function largeText(path) {
  const tab = await browser.tab({ width: 320, height: 720, touch: true, path });
  await tab.run(() => { document.documentElement.style.fontSize = '32px'; dispatchEvent(new Event('resize')); });
  await tab.wait(400);
  expect(`${path} fits 320 px with text at 200%`, await tab.run(() => document.documentElement.scrollWidth), 320);
}

async function sizes(path) {
  await Promise.all([320, 390, 411, 414, 600, 768, 1024, 1280, 1440, 1920].map(async width => {
    const tab = await browser.tab({ width, height: 900, touch: width < 600, slow: true, path });
    await tab.wait(250);
    expect(`${path} fits ${width} px`, await tab.run(() => {
      const wide = document.documentElement.clientWidth;
      const over = document.documentElement.scrollWidth > wide ? ['the page'] : [];
      for (const e of document.querySelectorAll('h1, h2, h3, h4, p, dt, dd, label, .copy, .ts-button, table, .file, .command, .folder, .rename')) {
        const box = e.getBoundingClientRect();
        if (box.width > 2 && (box.right > wide + 1 || box.left < -1) && !e.closest('pre, .scroll, .skip')) over.push(e.tagName + ' ' + e.textContent.trim().slice(0, 30));
      }
      return over.join('; ');
    }), '');
    // On the reference page, a line breaks elsewhere at 411 px in another code font, and at 414 px in another text font.
    if ([390, 411, 414, 1440].includes(width)) expect(`${path} does not jump while it loads at ${width} px`, await tab.run(() => new Promise(done => {
      let sum = 0;
      // Nobody touches this page. Chromium still sets hadRecentInput for half a second after the check sets the screen size.
      new PerformanceObserver(list => { for (const shift of list.getEntries()) sum += shift.value; }).observe({ type: 'layout-shift', buffered: true });
      setTimeout(() => done(sum), 1200);
    })), sum => sum < 0.02);
    if (width === 1440) {
      expect(`${path} has the right links to the docs in its menu and footer`, await tab.run(() => [...document.querySelectorAll('.menu a, footer a')].filter(a => /docs$/i.test(a.textContent)).map(a => `${a.textContent} ${a.getAttribute('href')}`).join()), pages[path]);
      expect(`${path} has unique ids and closed tags`, await tab.run(async () => {
        const ids = [...document.querySelectorAll('[id]')].map(e => e.id), twice = ids.filter((id, i) => ids.indexOf(id) < i);
        const source = (await (await fetch(location.pathname)).text()).replace(/<(script|style|!--)[\s\S]*?(<\/\1>|-->)/g, ''), empty = /^(meta|link|img|input|br|wbr|path)$/;
        const open = [];
        for (const [, end, name, self] of source.matchAll(/<(\/)?([a-z][a-z0-9]*)[^>]*?(\/)?>/gi)) {
          if (end) { if (open.pop() !== name) return 'crossed </' + name + '>'; } else if (!self && !empty.test(name)) open.push(name);
        }
        return [...twice, ...open].join();
      }), '');
      expect(`${path} has every link target`, await tab.run(async () => {
        const lost = [];
        for (const a of document.querySelectorAll('a[href]')) {
          const url = new URL(a.href);
          if (url.origin !== location.origin) continue;
          const page = url.pathname === location.pathname ? document : new DOMParser().parseFromString(await (await fetch(url.pathname)).text(), 'text/html');
          if (url.hash && !page.getElementById(url.hash.slice(1))) lost.push(a.getAttribute('href'));
        }
        return lost.join();
      }), '');
      expect(`${path} has one h1 and no skipped heading level`, await tab.run(() => {
        const levels = [...document.querySelectorAll('h1, h2, h3, h4')].map(h => Number(h.tagName[1]));
        return levels.filter(l => l === 1).length === 1 && levels.every((l, i) => !i || l - levels[i - 1] < 2);
      }), true);
      clean(path, tab);
    }
  }));
}

try {
  await Promise.all([demos(), scrolling(), calm(), plain(), phone(390, 844), phone(414, 896), slices(), contents(), copying(), ...Object.keys(pages).flatMap(path => [sizes(path), largeText(path)])]);
} finally { await browser.close(); }
const failed = results.filter(r => !r.ok).length;
console.log(results.map(r => r.line).join('\n') + `\n\n${results.length - failed} passed, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
