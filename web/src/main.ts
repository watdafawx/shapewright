import './style.css';
import { startApp } from './ui/app';
import { installDrawerBackdrop } from './ui/drawerBackdrop';

startApp()
  .then((app) => {
    // handy for tests and the console
    (window as unknown as { shapewright: unknown }).shapewright = app;
    document.documentElement.classList.add('ready');
    installDrawerBackdrop();
  })
  .catch((e: unknown) => {
    console.error(e);
    const msg = document.getElementById('boot-error');
    if (msg) {
      msg.hidden = false;
      const text = (e as Error).message;
      msg.textContent = `Shapewright failed to start: ${text}`;
      if (/webgl/i.test(text)) {
        msg.textContent += ' The 3D view needs WebGL. Firefox: Settings > General > Performance > untick "Use recommended performance settings" and tick "Use hardware acceleration when available", and check that webgl.disabled and privacy.resistFingerprinting are false in about:config. about:support shows the WebGL status. Chrome and Edge normally work.';
      }
    }
  });
