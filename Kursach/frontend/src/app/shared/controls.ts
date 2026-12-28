import { Component, input, signal } from '@angular/core';

@Component({
  selector: 'lf-secret',
  template: `
    <ng-content />
    <button type="button" class="eye" [attr.aria-label]="visible() ? 'Скрыть значение' : 'Показать значение'"
      [attr.aria-pressed]="visible()" (click)="visible.set(!visible())">
      <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
        <path d="M2 12Q12 -4 22 12Q12 28 2 12Z"/>
        <circle cx="12" cy="12" r="3"/>
        @if (visible()) { <path d="M3 3L21 21"/> }
      </svg>
    </button>`,
})
export class Secret {
  visible = signal(false);
}

const collator = new Intl.Collator('ru', { numeric: true, sensitivity: 'base' });
class Direction {
  column = -1;
  sign = 1;
  toggle(index: number) {
    this.sign = this.column === index ? -this.sign : 1;
    this.column = index;
  }
}

export class Sorting<T> extends Direction {
  constructor(private keys: Array<(row: T) => string | number | null>) { super(); }
  rows(items: T[]) {
    const key = this.keys[this.column];
    if (!key) return items;
    return [...items].sort((a, b) => {
      const x = key(a), y = key(b);
      if (x == null || y == null) return Number(x == null) - Number(y == null);
      return this.sign * (typeof x === 'number' && typeof y === 'number'
        ? x - y : collator.compare(String(x), String(y)));
    });
  }
}

@Component({
  selector: 'th[lfSort]',
  host: { '[attr.aria-sort]': 'active ? (lfSort().sign === 1 ? "ascending" : "descending") : null' },
  template: `<button type="button" class="sort" (click)="lfSort().toggle(index())">
    <ng-content /><span aria-hidden="true">{{ active ? (lfSort().sign === 1 ? '↑' : '↓') : '↕' }}</span>
  </button>`,
})
export class SortHeader {
  lfSort = input.required<Direction>();
  index = input.required<number>();
  get active() { return this.lfSort().column === this.index(); }
}
