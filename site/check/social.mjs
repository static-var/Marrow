// Checks what a link preview gets from the head of each page, and the size of its picture. It needs no browser and no network.
// node check/social.mjs
import { readFileSync } from 'node:fs';

const site = 'https://marrow.staticvar.dev/', root = new URL('..', import.meta.url);
const pages = [
  { file: 'index.html', url: site, image: 'img/marrow-home.png' },
  { file: 'reference.html', url: site + 'reference.html', image: 'img/marrow-reference.png' },
  { file: 'docs/index.html', url: site + 'docs/', image: 'img/marrow-docs.png' },
];
const results = [];
const check = (what, problem) => results.push({ ok: !problem, line: problem ? `FAIL  ${what}\n        ${problem}` : `pass  ${what}` });
const read = file => { try { return readFileSync(new URL(file, root)); } catch { return null; } };

/** The title, the canonical link and the meta tags in the head of a page. Each name has the list of its values. */
function tags(html) {
  const head = html.replace(/<!--[\s\S]*?-->/g, '').match(/<head>([\s\S]*?)<\/head>/)?.[1] ?? '', found = {};
  const add = (name, value = '') => (found[name] ??= []).push(value.trim());
  for (const [, title] of head.matchAll(/<title>([\s\S]*?)<\/title>/g)) add('title', title);
  for (const [, tag, rest] of head.matchAll(/<(meta|link)\b([^>]*)>/g)) {
    const at = Object.fromEntries([...rest.matchAll(/([\w:-]+)="([^"]*)"/g)].map(([, name, value]) => [name, value]));
    if (tag === 'meta' && (at.property ?? at.name)) add(at.property ?? at.name, at.content);
    if (tag === 'link' && at.rel === 'canonical') add('canonical', at.href);
  }
  return found;
}

/** Why this file is not a PNG of 1200 by 630, or nothing. */
function picture(file) {
  const png = read(file);
  if (!png) return 'the file is missing';
  if (png.toString('latin1', 0, 8) !== '\x89PNG\r\n\x1a\n') return 'the file is not a PNG';
  const size = `${png.readUInt32BE(16)} x ${png.readUInt32BE(20)}`;
  return size === '1200 x 630' ? '' : `the file is ${size}`;
}

const heads = [];
for (const { file, url, image } of pages) {
  check(`${image} is a PNG of 1200 x 630`, picture(image));
  const html = read(file);
  if (!html) { check(`${file} has a head for link previews`, 'the file is missing'); continue; }
  const found = tags(html.toString()), one = name => found[name]?.[0];
  heads.push({ file, title: one('title'), description: one('description') });
  const exact = {
    canonical: url, 'og:url': url, 'og:site_name': 'Marrow', 'og:locale': 'en_US', 'og:type': 'website',
    'og:image': site + image, 'og:image:secure_url': site + image, 'og:image:type': 'image/png', 'og:image:width': '1200', 'og:image:height': '630',
    'twitter:card': 'summary_large_image', 'twitter:image': site + image,
    'twitter:title': one('og:title'), 'twitter:description': one('og:description'), 'twitter:image:alt': one('og:image:alt'),
  };
  const names = ['title', 'description', 'og:title', 'og:description', 'og:image:alt', ...Object.keys(exact)];
  check(`${file} has each tag once, with text`, names.filter(name => found[name]?.length !== 1 || !found[name][0]).map(name => `${name}: ${JSON.stringify(found[name] ?? 'missing')}`).join('; '));
  check(`${file} has its own URL and picture, and the same words for each service`, Object.entries(exact).filter(([name, value]) => one(name) !== value).map(([name, value]) => `${name} is ${one(name)}, not ${value}`).join('; '));
}
for (const name of ['title', 'description']) {
  const twice = heads.filter((head, i) => heads.findIndex(other => other[name] === head[name]) < i);
  check(`No two pages have the same ${name}`, twice.map(head => head.file).join());
}

const failed = results.filter(result => !result.ok).length;
console.log(results.map(result => result.line).join('\n') + `\n\n${results.length - failed} passed, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
