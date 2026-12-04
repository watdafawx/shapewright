// The one keyboard-focus gate for viewport hotkeys: is the key event aimed at something people type into?
// Shared by app.ts, viewport.ts, gizmoLogic.ts (re-export), partGizmo.ts and sculptEdit.ts. No three, tiny DOM use only.

/** `<input type>` values whose keystrokes are text or digits (hotkeys must stay quiet there). Range, checkbox, radio, button, colour and file never type. */
const TEXT_INPUT = new Set(['', 'text', 'number', 'search', 'email', 'url', 'password', 'tel', 'date', 'time', 'datetime-local', 'month', 'week']);

/** True for text-like inputs, textareas, selects and contentEditable elements; false for sliders, checkboxes, radios, buttons, colour and file inputs. */
export function isTypingTarget(t: EventTarget | null): boolean {
  const el = t as { tagName?: string; isContentEditable?: boolean; type?: string } | null;
  if (!el || typeof el.tagName !== 'string') return false;
  if (el.isContentEditable === true) return true;
  const tag = el.tagName.toUpperCase();
  if (tag === 'TEXTAREA' || tag === 'SELECT') return true;
  if (tag === 'INPUT') return TEXT_INPUT.has((typeof el.type === 'string' ? el.type : '').toLowerCase());
  return false;
}

/** Like isTypingTarget but a `<select>` does not count: Ctrl+Z / Ctrl+V on a dropdown still reach the project (a select has no text to undo). */
export function isTextEntryTarget(t: EventTarget | null): boolean {
  const el = t as { tagName?: string } | null;
  return isTypingTarget(t) && String(el?.tagName).toUpperCase() !== 'SELECT';
}

/** Clicked controls that should hand the keyboard back to the viewport at once. */
const RELEASE = 'button, input[type="range"], input[type="checkbox"], input[type="radio"]';
/** ...except inside popups and dialogs, where focus belongs to the popup. */
const KEEP_FOCUS = '[role="dialog"], [role="menu"], [role="listbox"], dialog, .popover, .ctx-menu';

/**
 * After a pointer click or slider release, blur the control so G / R / T / E / WASD work straight away instead of being
 * swallowed by the focused button or slider. Keyboard use (Enter / arrows on a focused control) is untouched.
 * Returns the function that removes the listener.
 */
export function installBlurOnRelease(root: Document | HTMLElement = document): () => void {
  const onUp = (e: Event): void => {
    const t = e.target as HTMLElement | null;
    const el = t && typeof t.closest === 'function' ? (t.closest(RELEASE) as HTMLElement | null) : null;
    if (!el || el.closest(KEEP_FOCUS)) return;
    // after the click handlers ran: if one of them moved focus on purpose (opened a popup, focused a field), leave it
    setTimeout(() => { if (document.activeElement === el) el.blur(); }, 0);
  };
  root.addEventListener('pointerup', onUp);
  return () => root.removeEventListener('pointerup', onUp);
}

/** Shift, Ctrl, Alt, Meta and the lock keys on their own: pressing them never means a command (modal transforms let them through). */
export function isModifierKey(key: string): boolean {
  return key === 'Shift' || key === 'Control' || key === 'Alt' || key === 'Meta' || key === 'AltGraph' || key === 'CapsLock';
}
