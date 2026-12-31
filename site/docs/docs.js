'use strict';

const status = document.querySelector('#status');

function setUpCopy() {
  for (const code of document.querySelectorAll('[data-copy]')) {
    const name = code.dataset.copy;
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'copy';
    button.textContent = 'Copy';
    button.setAttribute('aria-label', `Copy ${name}`);
    let timer;
    button.addEventListener('click', async () => {
      let copied = true;
      try {
        await navigator.clipboard.writeText(code.textContent);
      } catch {
        copied = false;
        getSelection().selectAllChildren(code);
      }
      button.textContent = copied ? 'Copied' : 'Selected';
      status.textContent = copied ? `Copied ${name}` : `Could not copy. The ${name} is selected.`;
      clearTimeout(timer);
      timer = setTimeout(() => { button.textContent = 'Copy'; status.textContent = ''; }, 4000);
    });
    code.closest('.code').append(button);
  }
}

/** Marks the link to the last heading that is above the upper third of the window. */
function setUpContents() {
  const contents = document.querySelector('.contents');
  const entries = [...contents.querySelectorAll('a')].map((link) => ({ link, target: document.querySelector(link.hash) }));
  let current;
  const update = () => {
    const next = entries.findLast(({ target }) => target.getBoundingClientRect().top < innerHeight / 3)?.link;
    if (next === current) return;
    current?.removeAttribute('aria-current');
    next?.setAttribute('aria-current', 'location');
    current = next;
    const item = next?.closest('.contents > ol > li');
    if (item && contents.scrollWidth > contents.clientWidth) contents.scrollLeft = item.offsetLeft - (contents.clientWidth - item.offsetWidth) / 2;
  };
  let waiting = false;
  const schedule = () => {
    if (waiting) return;
    waiting = true;
    requestAnimationFrame(() => { waiting = false; update(); });
  };
  addEventListener('scroll', schedule, { passive: true });
  addEventListener('resize', schedule);
  update();
}

setUpCopy();
setUpContents();
