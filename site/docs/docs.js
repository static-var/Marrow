(() => {
  'use strict';
  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];

  // ---------- copy

  const status = $('#status');
  for (const button of $$('.copy')) {
    const code = $('code', button.parentElement), name = code.dataset.copy;
    button.addEventListener('click', async () => {
      let copied = true;
      try { await navigator.clipboard.writeText(code.textContent); } catch {
        getSelection().selectAllChildren(code);
        copied = document.execCommand('copy');
      }
      button.textContent = copied ? 'Copied' : 'Press Ctrl+C or ⌘C';
      status.textContent = copied ? `Copied ${name}.` : 'Could not copy. The text is selected.';
      clearTimeout(button.timer);
      clearTimeout(status.timer);
      button.timer = setTimeout(() => { button.textContent = 'Copy'; }, 4000);
      status.timer = setTimeout(() => { status.textContent = ''; }, 4000);
    });
  }

  // ---------- contents: marks the last heading above the upper third of the window

  const contents = $('.contents'), fold = $('details', contents), summary = $('summary', contents), here = $('span', summary);
  const entries = $$('a', contents).map(link => ({ link, heading: $(link.hash) }));
  let current;
  function mark() {
    const atEnd = scrollY + innerHeight > document.documentElement.scrollHeight - 2;
    const next = atEnd ? entries.at(-1) : entries.findLast(({ heading }) => heading.getBoundingClientRect().top < innerHeight / 3);
    if (next === current) return;
    current?.link.removeAttribute('aria-current');
    next?.link.setAttribute('aria-current', 'location');
    here.textContent = next?.link.textContent ?? '';
    current = next;
    show();
  }
  /** Scrolls the list until the marked link shows, or back to its start if no link has the mark. */
  function show() {
    const { link } = current ?? entries[0], box = link.offsetParent;
    if (!box) return;
    const top = link.offsetTop - box.scrollTop;
    if (!current) box.scrollTop = 0;
    else if (top < 0 || top + link.offsetHeight > box.clientHeight) box.scrollTop = link.offsetTop - box.clientHeight / 2;
  }
  let queued = false;
  const queue = () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; mark(); });
  };
  addEventListener('scroll', queue, { passive: true });
  addEventListener('resize', queue);
  mark();

  // The style sheet shows the summary on small screens only. There, the list covers the page while it is open.
  const folds = () => summary.offsetHeight > 0;
  const close = () => { if (folds()) fold.open = false; };
  fold.addEventListener('toggle', show);
  new ResizeObserver(() => { fold.open = !folds(); }).observe(summary);
  contents.addEventListener('click', event => { if (event.target.closest('a')) close(); });
  contents.addEventListener('focusout', event => { if (event.relatedTarget && !contents.contains(event.relatedTarget)) close(); });
  addEventListener('pointerdown', event => { if (!contents.contains(event.target)) close(); });
  addEventListener('keydown', event => {
    if (event.key !== 'Escape' || !folds() || !fold.open) return;
    close();
    summary.focus();
  });
})();
