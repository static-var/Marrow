(() => {
  'use strict';
  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
  const calm = matchMedia('(prefers-reduced-motion: reduce)');
  /** Tells a screen reader what changed, once the visitor pauses. */
  function say(text, wait = 700) {
    clearTimeout(say.timer);
    say.timer = setTimeout(() => { $('#status').textContent = text; }, wait);
  }
  const limit = (low, value, high) => Math.min(high, Math.max(low, value));

  // ---------- the bone: opens once, then closes while the opening scrolls away and again at the end

  const hero = $('[data-bone=hero]'), last = $('[data-bone=close]');
  let settled = true;
  function pose() {
    if (calm.matches) { for (const bone of [hero, last]) bone.style.removeProperty('--open'); return; }
    const height = innerHeight;
    if (settled) hero.style.setProperty('--open', 1 - 0.8 * limit(0, (scrollY - 0.12 * height) / (0.75 * height), 1));
    const box = last.getBoundingClientRect(), middle = box.top + box.height / 2;
    last.style.setProperty('--open', limit(0, (middle - 0.66 * height) / (0.4 * height), 1));
  }
  let queued = false;
  addEventListener('scroll', () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; pose(); });
  }, { passive: true });
  addEventListener('resize', pose);
  calm.addEventListener('change', pose);
  if (!calm.matches && scrollY < innerHeight / 4) {
    settled = false;
    hero.classList.add('is-shut');
    const ready = Promise.all($$('img', hero).map(image => image.decode().catch(() => {})));
    Promise.race([ready, new Promise(done => setTimeout(done, 1500))]).then(() => requestAnimationFrame(() => {
      hero.classList.add('is-moving');
      hero.classList.remove('is-shut');
      setTimeout(() => { settled = true; hero.classList.remove('is-moving'); pose(); }, 1200);
    }));
  }
  pose();

  // ---------- demos: Blood takes over the HTML that it made when the page was built

  const demos = $$('[data-bw-island=demo]');
  /** Turns off a demo whose Blood code doesn't run. The page then says so. */
  function stop(demo) {
    demo.classList.add('stopped');
    $('input', demo).disabled = true;
  }
  // All running demos share one instance of the module, and it can't run again after a trap. This watches the calls to it,
  // because the browser hides the error from the `error` event of a page that is opened as a file.
  const instantiate = window.WebAssembly?.instantiate;
  const watch = async (...source) => {
    const result = await instantiate(...source), call = result.exports?.bw_call;
    if (!call) return result;
    const bw_call = (...input) => {
      try { return call(...input); } catch (error) { $$('[data-bw-hydrated]').forEach(stop); throw error; }
    };
    return { exports: { ...result.exports, bw_call } };
  };
  if (instantiate) WebAssembly.instantiate = watch;
  /** The module as a script, because a page that is opened as a file can't fetch it. */
  const module = location.protocol === 'file:' && new Promise((done, failed) =>
    document.head.append(Object.assign(document.createElement('script'), { src: 'wasm/demos.js', onload: done, onerror: failed })));
  async function start(demo) {
    if (module) { await module; demo.dataset.bwSrc = MarrowDemos; }
    if (!await __bwBoot(demo)) stop(demo);
  }
  // Once every demo runs or has stopped, the page gives `instantiate` back, unless another script has replaced `watch`.
  Promise.allSettled(demos.map(demo => start(demo).catch(() => stop(demo)))).then(() => {
    if (window.WebAssembly?.instantiate === watch) WebAssembly.instantiate = instantiate;
  });

  /** Tells a screen reader that the demo in this section stopped, or else what Blood changed there. */
  function tell(section, line) {
    $(section).addEventListener('input', () => {
      if ($(`${section} .stopped`)) say($(`${section} .is-stopped`).textContent);
      else if (line) say(line());
    });
  }
  tell('#call'); // Its slider says both temperatures itself.
  tell('#text', () => {
    const count = $('#words-count').textContent;
    return count === '0' ? 'No words. The average throws.' : `${count} ${count === '1' ? 'word' : 'words'}, ${$('#words-average').textContent} bytes on average.`;
  });
  tell('#packages', () => $('#wave-state').textContent);

  // ---------- layers: the step in the middle of the screen lights its part of the slice

  const build = $('#build');
  const seen = new IntersectionObserver(entries => {
    for (const entry of entries) if (entry.isIntersecting) build.dataset.layer = entry.target.dataset.layer;
  }, { rootMargin: '-55% 0px -40% 0px' });
  for (const step of $$('.layers > li')) seen.observe(step);

  // ---------- targets: on a small screen the facts can be below the edge

  $('.pick').addEventListener('change', () => $('.details').scrollIntoView({ block: 'nearest', behavior: calm.matches ? 'instant' : 'smooth' }));

  // ---------- copy

  for (const button of $$('.copy')) button.addEventListener('click', async () => {
    const text = button.dataset.copy === 'file' ? $('code', button.closest('.file')).textContent + '\n' : $('code', button.parentElement).textContent;
    const name = button.closest('.file')?.dataset.path ?? 'the command', before = button.dataset.label ??= button.textContent;
    let done = true;
    try { await navigator.clipboard.writeText(text); } catch {
      getSelection().selectAllChildren($('code', button.closest('.file, .command')));
      done = document.execCommand('copy');
    }
    button.textContent = done ? 'Copied' : 'Press Ctrl+C or ⌘C';
    say(done ? `Copied ${name}.` : `${name} is selected. Copy it with the keyboard.`, 0);
    clearTimeout(button.timer);
    button.timer = setTimeout(() => { button.textContent = before; }, 2200);
  });
})();
