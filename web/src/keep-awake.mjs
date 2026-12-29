const key = "usuals-keep-awake";
export function readKeepAwake(storage) {
  try { return storage.getItem(key) === "true"; } catch { return false; }
}
export function writeKeepAwake(enabled, storage) {
  try { storage.setItem(key, String(enabled)); } catch { /* The live choice still works without storage. */ }
}

/** Holds the screen on while it is wanted. The browser ends the lock whenever the page is hidden, so ask again after that. */
export class ScreenAwake {
  #lock = null;
  #wanted = false;
  #asking = false;
  constructor(wakeLock) { this.wakeLock = wakeLock; }
  get supported() { return !!this.wakeLock; }
  async want(wanted) {
    this.#wanted = wanted && this.supported;
    if (!this.#wanted) {
      const lock = this.#lock;
      this.#lock = null;
      await lock?.release().catch(() => {});
      return;
    }
    if (this.#asking || this.#lock && !this.#lock.released) return;
    this.#asking = true;
    try {
      const lock = await this.wakeLock.request("screen");
      if (this.#wanted) this.#lock = lock; else await lock.release();
    } catch { /* Refused, such as on a low battery or a hidden page. The next return to the page asks again. */ }
    finally { this.#asking = false; }
  }
}
