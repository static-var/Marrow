// Makes the pictures for link previews: img/marrow-home.png, img/marrow-docs.png and img/marrow-reference.png.
// CHROME_PATH=<browser> node art/share.mjs
// Each card goes closer to the bone: all of it, one slice, the cells inside.
// Some sites cut a card to its middle 1200 x 600, so words and whole objects keep clear of the top and bottom.
import { fileURLToPath } from 'node:url';
import { open } from '../check/browser.mjs';

const slices = [0, 1, 2, 3, 4, 5, 6].map(i => `<span class="slice s${i}"><img src="img/slice-${i}.webp"></span>`).join('');
const cards = {
  home: {
    body: `<div class="bone"><img class="shadow" src="img/shadow.webp">${slices}</div><b>Marrow</b><h1>Call Blood code<br>from Kotlin</h1>`,
    css: `.bone { position: absolute; inline-size: 1000px; left: 100px; top: 43px; }
      .shadow { --spot: 21% 30% at 27% 70%; }
      b { left: 53px; top: 36px; font-size: 90px; line-height: 1; }
      h1 { right: 58px; bottom: 49px; font-size: 98px; text-align: end; }`,
  },
  docs: {
    body: '<img class="shadow" src="img/shadow.webp"><img class="object" src="img/cut.webp"><h1><b>Marrow</b><br>Docs</h1><p>Build your first project.</p>',
    css: `.shadow { --spot: 27% 25% at 30% 72%; inline-size: 1040px; left: 54px; top: 159px; opacity: .85; }
      .object { inline-size: 488px; left: 60px; top: 47px; }
      h1 { left: 621px; top: 108px; font-size: 152px; }
      p { left: 628px; top: 432px; }`,
  },
  reference: {
    body: '<img class="object" src="img/slice-6.webp"><h1><b>Marrow</b><br>Reference</h1><p>Plugin settings<br>and tasks.</p>',
    css: `.object { inline-size: 760px; left: 620px; top: -176px; }
      h1 { left: 52px; top: 30px; font-size: 124px; }
      p { left: 56px; bottom: 48px; font-size: 64px; }`,
  },
};
const page = ({ body, css }) => `<!doctype html><html lang="en"><meta charset="utf-8"><link rel="icon" href="img/icon.png">
  <link rel="stylesheet" href="fonts/familjen-grotesk.css"><link rel="stylesheet" href="css/site.css"><link rel="stylesheet" href="css/bone.css">
  <style>
    body { block-size: 630px; overflow: hidden; }
    body > * { position: absolute; }
    .shadow { mask: radial-gradient(var(--spot), #000 20%, rgb(0 0 0 / .3) 62%, rgb(0 0 0 / .08) 82%, transparent); }
    b { font-weight: 680; letter-spacing: -.025em; }
    h1 { font-weight: 410; letter-spacing: -.028em; line-height: .97; }
    p { font-size: 56px; font-weight: 460; letter-spacing: -.018em; line-height: 1.06; }
    ${css}
  </style>${body}</html>`;

const browser = await open();
try {
  for (const [name, card] of Object.entries(cards)) {
    const tab = await browser.tab({ width: 1200, height: 630, path: 'card.html', changed: { 'card.html': { body: Buffer.from(page(card)) } } });
    await tab.run(async () => { await document.fonts.load('1em "Familjen Grotesk"'); await Promise.all([...document.images].map(image => image.decode())); });
    if (tab.problems.length) throw Error(tab.problems.join('\n'));
    await tab.shot(fileURLToPath(new URL(`../img/marrow-${name}.png`, import.meta.url)));
  }
} finally { await browser.close(); }
