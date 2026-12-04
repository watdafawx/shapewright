// Narrow layouts: the left / right panels float over the view. A tap on the dimmed view behind an open drawer closes it
// (by pressing its own toggle, so the app's state and aria-pressed stay the single source of truth). No app.ts changes.

const NARROW = '(max-width: 1020px)';

export function installDrawerBackdrop(): void {
  const app = document.getElementById('app');
  if (!app) return;
  const mq = window.matchMedia(NARROW);
  const backdrop = document.createElement('div');
  backdrop.className = 'drawer-backdrop';
  backdrop.hidden = true;
  backdrop.setAttribute('aria-hidden', 'true');
  document.body.appendChild(backdrop);

  const anyOpen = (): boolean => mq.matches && (!app.classList.contains('hide-left') || !app.classList.contains('hide-right'));
  const update = (): void => { backdrop.hidden = !anyOpen(); };
  const closeAll = (): void => {
    for (const b of document.querySelectorAll<HTMLButtonElement>('.panel-toggle[aria-pressed="true"]')) b.click();
  };
  backdrop.addEventListener('pointerdown', (e) => { e.preventDefault(); closeAll(); });
  new MutationObserver(update).observe(app, { attributes: true, attributeFilter: ['class'] });
  mq.addEventListener('change', update);
  update();
}
