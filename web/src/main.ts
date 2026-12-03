import './style.css';
import { startApp } from './ui/app';

startApp()
  .then((app) => {
    // handy for tests and the console
    (window as unknown as { shapewright: unknown }).shapewright = app;
    document.documentElement.classList.add('ready');
  })
  .catch((e: unknown) => {
    console.error(e);
    const msg = document.getElementById('boot-error');
    if (msg) { msg.hidden = false; msg.textContent = `Shapewright failed to start: ${(e as Error).message}`; }
  });
