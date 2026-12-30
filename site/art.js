'use strict';

// The layers from the lowest to the highest.
const LAYERS = [
  [226, 229, 228], [196, 207, 212], [142, 165, 178], [73, 104, 127], [30, 52, 74], [18, 21, 28],
  [92, 18, 12], [160, 32, 16], [228, 55, 26], [252, 98, 58], [255, 151, 112], [255, 200, 172],
  [250, 236, 222], [255, 200, 172], [246, 84, 44], [204, 42, 18], [120, 20, 12], [22, 20, 26],
];

/** The height of the relief. x runs from 0 to 16 and y from 0 to 9. */
function relief(x, y) {
  const u = x + 0.55 * Math.sin(y * 0.72 + 1.1) + 0.16 * Math.sin(y * 1.9 + x * 0.6);
  const v = y + 0.62 * Math.sin(x * 0.58 + 0.4) + 0.14 * Math.sin(x * 1.7 - y * 0.8);
  const hill = (cx, cy, rx, ry) => Math.exp(-(((u - cx) / rx) ** 2) - ((v - cy) / ry) ** 2);
  const body = 1.02 * hill(6.6, 4.9, 3.5, 2.7) + 0.74 * hill(12.6, 3.4, 2.5, 2.3) + 0.5 * hill(1.2, 8, 2.4, 2) + 0.42 * hill(15.4, 8.6, 2.2, 1.9);
  const signal = 0.05 * Math.sin(u * 2.1 + Math.sin(v * 1.3)) * Math.sin(v * 1.6 + 0.8);
  return Math.max(0, Math.min(0.999, 0.05 + 0.92 * body + signal)) * LAYERS.length;
}

const pause = () => new Promise((done) => setTimeout(done));

/** Draws the picture and returns three bytes for each pixel. It pauses often so that the page stays responsive. */
async function drawArt(width, height) {
  const margin = 32, stride = width + margin * 2, unit = 16 / width;
  const heights = new Float32Array(stride * (height + margin * 2));
  for (let y = 0, i = 0; y < height + margin * 2; y++) {
    if (y % 60 === 0) await pause();
    for (let x = 0; x < stride; x++) heights[i++] = relief((x - margin) * unit, (y - margin) * unit);
  }

  const rgb = new Uint8Array(width * height * 3);
  for (let y = 0, out = 0; y < height; y++) {
    if (y % 60 === 0) await pause();
    for (let x = 0; x < width; x++) {
      const i = (y + margin) * stride + x + margin;
      const h = heights[i], layer = Math.floor(h);
      const dx = heights[i + 1] - heights[i - 1], dy = heights[i + stride] - heights[i - stride];
      const slope = Math.hypot(dx, dy) / 2 + 1e-5;
      const edge = (h - layer) / slope;

      // A higher layer between this pixel and the light casts a shadow.
      let shade = 0;
      for (let step = 1; step <= 12; step++) {
        const above = heights[i - step * (2 * stride + 1)] - layer - 1;
        if (above > 0) shade += (1 - step / 13) * Math.min(1, above * 4 + 0.35);
      }
      const facing = (dx + dy * 1.8) / (slope * 4.2);
      const rim = edge < 3.5 ? facing * (1 - edge / 3.5) * 0.5 : 0;
      const noise = Math.sin(x * 12.9898 + y * 78.233) * 43758.5453;
      const light = (1.03 + facing * 0.05 * Math.min(1, slope * 60) - Math.min(0.62, shade * 0.12)) + (noise - Math.floor(noise) - 0.5) * 0.035;

      const top = LAYERS[layer], under = LAYERS[Math.max(0, layer - 1)];
      const cover = Math.min(1, edge);
      for (let c = 0; c < 3; c++) {
        const base = under[c] * (facing > 0 ? 1 : 0.5) * (1 - cover) + (top[c] * light + rim * 150) * cover;
        rgb[out++] = Math.max(0, Math.min(255, base));
      }
    }
  }
  return rgb;
}
