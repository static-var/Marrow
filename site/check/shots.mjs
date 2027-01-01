// Screenshots of every section, one screen at a time.
// node check/shots.mjs <folder> [1440x900] [section,section] [page.html]
import { mkdirSync } from 'node:fs';
import { open } from './browser.mjs';

const [folder = 'check/shots', size = '1440x900', only, path = 'index.html'] = process.argv.slice(2);
const [width, height] = size.split('x').map(Number);
mkdirSync(folder, { recursive: true });
const browser = await open();
const screen = { width, height, touch: width < 600, scale: width < 600 ? 2 : 1, path };

async function section(tab, name) {
  await tab.wait(name === 'top' ? 2400 : 250);
  const steps = await tab.run((name, height) => {
    document.documentElement.style.scrollBehavior = 'auto';
    for (const image of document.images) image.loading = 'eager';
    const box = document.getElementById(name).getBoundingClientRect();
    scrollTo(0, box.top + scrollY);
    return Math.max(1, Math.ceil((box.height - 80) / height));
  }, name, height);
  await tab.run(() => Promise.all([...document.images].map(image => image.decode().catch(() => {}))));
  for (let i = 0; i < steps; i++) {
    if (i) await tab.run(height => scrollBy(0, height), height);
    await tab.wait(420);
    await tab.shot(`${folder}/${name}${i ? '-' + i : ''}.jpg`);
  }
}

try {
  const first = await browser.tab(screen);
  const names = only ? only.split(',') : await first.run(() => ['top', ...[...document.querySelectorAll('main > section')].map(s => s.id)]);
  const problems = new Set();
  await Promise.all([0, 1, 2, 3, 4].map(async lane => {
    const tab = lane ? await browser.tab(screen) : first;
    for (const name of names.filter((_, i) => i % 5 === lane)) await section(tab, name);
    for (const problem of tab.problems) problems.add(problem);
  }));
  if (problems.size) console.log([...problems].join('\n'));
} finally { await browser.close(); }
