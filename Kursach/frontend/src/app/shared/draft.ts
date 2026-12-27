import { Component, HostListener, input } from '@angular/core';
import { Store } from '../core/store';

export function prefix(store: Store) {
  const w = store.data();
  return 'lexflow:draft:1:' + (w.live ? 'live' : 'demo') + ':' + w.me.id + ':';
}

// Callers provide only editable fields, never credentials or confirmation flags.
export class Draft<T> {
  private key: string;
  private initial: string;
  private last: string;
  private done = false;
  saved = false;
  restored = false;
  failed = false;

  constructor(store: Store, slot: string, private read: () => T, private apply: (data: T) => void) {
    this.key = prefix(store) + slot;
    this.initial = this.last = JSON.stringify(read());
    try {
      const raw = localStorage.getItem(this.key);
      if (raw) {
        apply(JSON.parse(raw));
        this.last = JSON.stringify(read());
        this.saved = this.restored = true;
      }
    } catch { this.failed = true; }
  }

  write(force = false) {
    if (this.done) return;
    const value = JSON.stringify(this.read());
    if (!force && value === this.last) return;
    try {
      if (!force && value === this.initial) {
        localStorage.removeItem(this.key);
        this.saved = this.restored = false;
      } else {
        localStorage.setItem(this.key, value);
        this.saved = true;
      }
      this.last = value;
      this.failed = false;
    } catch { this.failed = true; }
  }

  finish() {
    this.done = true;
    try { localStorage.removeItem(this.key); } catch { this.failed = true; }
  }

  discard() {
    this.finish();
    this.apply(JSON.parse(this.initial));
    this.last = this.initial;
    this.done = this.saved = this.restored = false;
  }
}

@Component({
  selector: 'lf-draft',
  template: `
    <div class="draft-bar">
      <small role="status">{{ draft().failed ? 'Не удалось сохранить в браузере' :
        draft().restored ? 'Черновик восстановлен' :
        draft().saved ? 'Черновик сохранён в браузере' : 'Автосохранение в браузере' }}</small>
      @if (!compact()) {
        <button class="link" type="button" (click)="draft().write(true)">Сохранить черновик</button>
      }
      @if (draft().saved) {
        <button class="link" type="button" (click)="remove()">Сбросить черновик</button>
      }
    </div>`,
})
export class DraftBar {
  draft = input.required<Pick<Draft<unknown>, 'write' | 'saved' | 'restored' | 'failed' | 'discard'>>();
  compact = input(false);
  @HostListener('window:pagehide')
  @HostListener('document:visibilitychange')
  ngDoCheck() { this.draft().write(); }
  remove() {
    if (window.confirm('Сбросить черновик и вернуть исходные значения?')) this.draft().discard();
  }
}
