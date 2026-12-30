'use strict';

const WIDTH = 1920, HEIGHT = 1080;
const $ = (selector) => document.querySelector(selector);

/** The formula from native/filter.blood. */
const gray = (r, g, b) => Math.floor((77 * r + 150 * g + 29 * b + 128) / 256);

/** Copies a rectangle of the picture into a canvas, in color or in gray. */
function paint(canvas, rgb, left, top, inGray) {
  const { width, height } = canvas;
  const image = new ImageData(width, height);
  for (let y = 0, out = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = ((top + y) * WIDTH + left + x) * 3;
      const r = rgb[i], g = rgb[i + 1], b = rgb[i + 2];
      const value = gray(r, g, b);
      image.data[out++] = inGray ? value : r;
      image.data[out++] = inGray ? value : g;
      image.data[out++] = inGray ? value : b;
      image.data[out++] = 255;
    }
  }
  canvas.getContext('2d').putImageData(image, 0, 0);
}

/** Replaces a prepared image with a canvas of the same size. */
function toCanvas(image, draw) {
  const canvas = document.createElement('canvas');
  canvas.width = image.getAttribute('width');
  canvas.height = image.getAttribute('height');
  canvas.setAttribute('role', 'img');
  canvas.setAttribute('aria-label', image.alt);
  draw(canvas);
  image.replaceWith(canvas);
}

/** Calls move with the pointer position from 0 to 1 while a pointer is down on the area. */
function onDrag(area, input, move) {
  const report = (event) => {
    const box = area.getBoundingClientRect();
    const inside = (value) => Math.max(0, Math.min(1, value));
    move(inside((event.clientX - box.left) / box.width), inside((event.clientY - box.top) / box.height));
  };
  area.addEventListener('pointerdown', (event) => {
    if (event.button !== 0) return;
    event.preventDefault();
    area.setPointerCapture(event.pointerId);
    input.focus({ preventScroll: true, focusVisible: false });
    report(event);
  });
  area.addEventListener('pointermove', (event) => {
    if (area.hasPointerCapture(event.pointerId)) report(event);
  });
}

function setUpReveal() {
  const area = $('.reveal'), input = $('#seam');
  if (matchMedia('(max-width: 760px)').matches) input.value = 50;
  const show = () => {
    area.style.setProperty('--cut', `${input.value}%`);
    input.setAttribute('aria-valuetext', `${Math.round(input.value)}% RGB input, ${100 - Math.round(input.value)}% grayscale output`);
  };
  input.addEventListener('input', show);
  onDrag(area, input, (x) => { input.value = x * 100; show(); });
}

function setUpPixels(rgb) {
  const area = $('.patches'), input = $('#pixel');
  const { left, top, columns, rows } = Object.fromEntries(Object.entries(area.dataset).map(([key, value]) => [key, Number(value)]));
  for (const image of area.querySelectorAll('img')) {
    toCanvas(image, (canvas) => paint(canvas, rgb, left, top, image.closest('.gray') !== null));
  }

  const select = (index) => {
    input.value = index;
    const column = index % columns, row = Math.floor(index / columns);
    const start = ((top + row) * WIDTH + left + column) * 3;
    const [r, g, b] = rgb.subarray(start, start + 3);
    const result = gray(r, g, b);
    area.style.setProperty('--column', column);
    area.style.setProperty('--row', row);
    $('#red').textContent = r;
    $('#green').textContent = g;
    $('#blue').textContent = b;
    $('#result').textContent = result;
    $('#before').style.background = `rgb(${r} ${g} ${b})`;
    $('#after').style.background = `rgb(${result} ${result} ${result})`;
    input.setAttribute('aria-valuetext', `Column ${column + 1}, row ${row + 1}. Red ${r}, green ${g}, blue ${b}. Gray ${result}.`);
  };
  input.addEventListener('input', () => select(Number(input.value)));
  input.addEventListener('keydown', (event) => {
    const step = { ArrowUp: -columns, ArrowDown: columns }[event.key];
    if (!step) return;
    event.preventDefault();
    const next = Number(input.value) + step;
    if (next >= 0 && next < columns * rows) select(next);
  });
  for (const patch of area.querySelectorAll('.patch')) {
    onDrag(patch, input, (x, y) => {
      select(Math.min(rows - 1, Math.floor(y * rows)) * columns + Math.min(columns - 1, Math.floor(x * columns)));
    });
  }
  select(Number(input.value));
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    const area = document.createElement('textarea');
    area.value = text;
    area.className = 'unseen';
    document.body.append(area);
    area.select();
    const copied = document.execCommand('copy');
    area.remove();
    return copied;
  }
}

function setUpCopy() {
  for (const code of document.querySelectorAll('[data-copy]')) {
    const button = document.createElement('button');
    // The file name is already visible above the code, so only screen readers need it on the button.
    const name = document.createElement('span');
    name.textContent = ` ${code.dataset.copy}`;
    name.className = code.closest('.code').querySelector('h4') ? 'unseen' : '';
    const label = ['Copy', name];
    button.type = 'button';
    button.className = 'copy';
    button.append(...label);
    let timer;
    button.addEventListener('click', async () => {
      const copied = await copyText(code.textContent);
      button.focus({ preventScroll: true });
      if (!copied) getSelection().selectAllChildren(code);
      button.textContent = copied ? 'Copied' : 'Selected. Press ⌘C or Ctrl+C';
      $('#status').textContent = copied ? `Copied ${code.dataset.copy}` : `Could not copy. The ${code.dataset.copy} is selected.`;
      clearTimeout(timer);
      timer = setTimeout(() => { button.replaceChildren(...label); $('#status').textContent = ''; }, 4000);
    });
    code.closest('.code').append(button);
  }
}

// Each unit applies when the longer time is at least the given number of nanoseconds.
const UNITS = [{ name: 'ms', size: 1e6, from: 5e5 }, { name: 'µs', size: 1e3, from: 1e3 }, { name: 'ns', size: 1, from: 0 }];

function setUpChart() {
  const chart = $('.chart');
  const results = new Map([...document.querySelectorAll('#results tbody tr')].map((row) => {
    const read = (name) => row.querySelector(`[data-${name}]`).dataset[name].split(' ').map(Number);
    return [`${row.dataset.runtime} ${row.dataset.pixels}`, { kotlin: read('kotlin'), blood: read('blood') }];
  }));

  const show = () => {
    const choice = new FormData($('#choice'));
    const runtime = choice.get('runtime'), pixels = Number(choice.get('pixels'));
    const result = results.get(`${runtime} ${pixels}`);
    const largest = Math.max(result.kotlin[2], result.blood[2]);
    const unit = UNITS.find(({ from }) => largest >= from);
    const format = (ns) => {
      const value = ns / unit.size;
      return `${value.toFixed(unit.name === 'ms' ? 3 : value < 10 ? 2 : 1)} ${unit.name}`;
    };

    const rough = largest / unit.size / 4;
    const power = 10 ** Math.floor(Math.log10(rough));
    const tick = [1, 2, 2.5, 5, 10].find((n) => n * power >= rough) * power;
    const count = Math.ceil(largest / unit.size / tick);
    const end = tick * count * unit.size;
    chart.querySelector('.axis').replaceChildren(...Array.from({ length: count + 1 }, (_, i) => {
      const label = document.createElement('span');
      label.style.setProperty('--at', i / count);
      label.textContent = `${Number((tick * i).toPrecision(3))}${i === count ? ` ${unit.name}` : ''}`;
      return label;
    }));

    for (const side of ['kotlin', 'blood']) {
      const [median, low, high] = result[side];
      const row = chart.querySelector(`.${side}`);
      row.style.setProperty('--median', median / end);
      row.style.setProperty('--low', low / end);
      row.style.setProperty('--high', high / end);
      row.querySelector('.value').textContent = format(median);
      row.querySelector('.range').textContent = `Range of 11 runs: ${format(low)} to ${format(high)}`;
    }

    const ratio = result.kotlin[0] / result.blood[0];
    $('#ratio').textContent = `${ratio.toFixed(ratio < 0.01 ? 3 : 2)}×`;
    $('#winner').textContent = `${ratio > 1 ? 'Blood' : 'Kotlin'} is faster for ${pixels.toLocaleString('en')} ${pixels === 1 ? 'pixel' : 'pixels'} on ${runtime === 'jvm' ? 'the JVM' : 'Kotlin/Native'}.`;
  };
  $('#choice').addEventListener('change', show);
  $('#results').open = false;
  show();
}

setUpReveal();
setUpCopy();
setUpChart();
drawArt(WIDTH, HEIGHT).then((rgb) => {
  toCanvas($('.reveal .color img'), (canvas) => paint(canvas, rgb, 0, 0, false));
  toCanvas($('.reveal .gray img'), (canvas) => paint(canvas, rgb, 0, 0, true));
  setUpPixels(rgb);
  document.documentElement.classList.add('drawn');
});
