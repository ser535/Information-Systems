import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { RequestLog } from './request-log';

interface Entry {
  name: string | null;
  installation: string | null;
  max_users: number;
  expires: number | null;
}
export interface License extends Entry {
  id: number;
  revision: number;
  last_seen: number | null;
  revoked: number;
}
interface EventRow extends Entry {
  at: number;
  event: string;
}
type Action = 'revoke' | 'restore' | 'release';
type Page = 'issue' | 'key' | 'details' | 'history' | Action;

const labels: Record<string, string> = {
  issue: 'Выдача ключа',
  rename: 'Изменение названия',
  limit: 'Изменение лимита',
  expiry: 'Изменение срока',
  release: 'Сброс привязки',
  revoke: 'Отзыв',
  restore: 'Восстановление',
  activate: 'Активация',
  sync: 'Синхронизация',
  deactivate: 'Деактивация',
};

@Component({
  selector: 'lf-admin',
  templateUrl: './admin.html',
  imports: [FormsModule, DatePipe, RequestLog],
})
export class Admin {
  private http = inject(HttpClient);
  private dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private csrf = '';
  signed = signal(false);
  ready = signal(false);
  busy = signal(false);
  error = signal('');
  notice = signal('');
  items = signal<License[]>([]);
  page = signal<Page | null>(null);
  query = '';
  filter = '';
  username = '';
  password = '';
  shown = false;
  selected: License | null = null;
  events: EventRow[] = [];
  name = '';
  limit: number | null = 5;
  until = '';
  forever = true;
  issued: { number: number; key: string } | null = null;
  copied = signal(false);
  actions: Record<Action, string> = {
    revoke: 'Отозвать',
    restore: 'Восстановить',
    release: 'Освободить привязку',
  };
  statuses: Record<string, string> = {
    free: 'Свободна',
    bound: 'Привязана',
    revoked: 'Отозвана',
    expired: 'Истекла',
  };

  constructor() {
    void this.run(async () => {
      await this.session();
      if (this.signed()) await this.load();
    });
  }

  private get<T>(path: string) {
    return firstValueFrom(this.http.get<T>('/api/admin/' + path));
  }
  private post<T>(path: string, body: object) {
    return firstValueFrom(
      this.http.post<T>('/api/admin/' + path, body, { headers: { 'X-CSRF-TOKEN': this.csrf } }),
    );
  }
  private async session() {
    const s = await this.get<{ authenticated: boolean; csrf: string }>('session');
    this.csrf = s.csrf;
    this.signed.set(s.authenticated);
  }
  private async load() {
    const rows = await this.get<License[]>('licenses');
    if (!this.signed()) return;
    const current = new Map(this.items().map((row) => [row.id, row]));
    for (const row of rows) {
      if ((current.get(row.id)?.revision ?? -1) <= row.revision) current.set(row.id, row);
    }
    this.items.set([...current.values()].sort((a, b) => b.id - a.id));
  }
  updateLicense(row: License) {
    // Replace the list row only. An open form keeps its original revision for conflict checks.
    this.items.update((rows) =>
      rows.some((item) => item.id === row.id)
        ? rows.map((item) => (item.id === row.id && row.revision > item.revision ? row : item))
        : [row, ...rows].sort((a, b) => b.id - a.id),
    );
  }
  private reset() {
    this.close();
    this.items.set([]);
    this.signed.set(false);
    this.csrf = '';
    this.password = '';
    this.shown = false;
    this.query = '';
    this.filter = '';
  }

  private async run(task: () => Promise<void>) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await task();
    } catch (e) {
      if (e instanceof HttpErrorResponse && [401, 403].includes(e.status)) {
        const expired = this.signed();
        this.reset();
        this.error.set(expired ? 'Сеанс завершён. Войдите снова.' : 'Проверьте логин и пароль.');
      } else if (e instanceof HttpErrorResponse && e.status === 409) {
        this.close();
        this.error.set('Лицензия изменилась. Проверьте обновлённые данные и откройте её снова.');
        try {
          await this.load();
        } catch {
          this.error.set('Обновите список перед изменением лицензии.');
        }
      } else
        this.error.set(
          e instanceof HttpErrorResponse && e.status === 400
            ? 'Проверьте лимит пользователей и срок действия.'
            : 'Не удалось выполнить запрос. Проверьте соединение и обновите список.',
        );
    } finally {
      this.busy.set(false);
      this.ready.set(true);
    }
  }
  login() {
    return this.run(async () => {
      if (!this.csrf) await this.session();
      await this.post(
        'login',
        new HttpParams().set('username', this.username.trim()).set('password', this.password),
      );
      this.password = '';
      this.shown = false;
      await this.session();
      await this.load();
    });
  }
  sessionEnded() {
    if (!this.signed()) return;
    this.reset();
    this.error.set('Сеанс завершён. Войдите снова.');
  }
  logout() {
    return this.run(async () => {
      await this.post('logout', {});
      this.reset();
    });
  }
  refresh() {
    return this.run(() => this.load());
  }

  status(row: License) {
    return row.revoked
      ? 'revoked'
      : row.expires !== null && row.expires * 1000 <= Date.now()
        ? 'expired'
        : row.installation
          ? 'bound'
          : 'free';
  }
  get filtered() {
    const term = this.query.toLowerCase().trim().replace(/^№\s*/, '');
    return this.items().filter(
      (row) =>
        (!this.filter || this.status(row) === this.filter) &&
        (!term ||
          String(row.id) === term ||
          !!row.name?.toLowerCase().includes(term) ||
          !!row.installation?.toLowerCase().includes(term)),
    );
  }
  clear() {
    this.query = '';
    this.filter = '';
  }
  private local(ts: number) {
    const d = new Date(ts * 1000);
    return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 19);
  }
  open(row: License | null) {
    this.selected = row;
    this.name = row?.name ?? '';
    this.limit = row?.max_users ?? 5;
    this.forever = !row?.expires;
    this.until = row?.expires ? this.local(row.expires) : '';
    this.error.set('');
    this.notice.set('');
    this.page.set(row ? 'details' : 'issue');
    this.dialog().nativeElement.showModal();
  }
  close() {
    this.dialog().nativeElement.close();
    this.page.set(null);
    this.error.set('');
    this.selected = null;
    this.issued = null;
    this.events = [];
    this.copied.set(false);
  }
  go(page: Page) {
    this.error.set('');
    this.page.set(page);
  }
  history() {
    return this.run(async () => {
      this.events = await this.get<EventRow[]>('licenses/' + this.selected!.id + '/history');
      this.go('history');
    });
  }
  eventTitle(event: string) {
    const [action, result] = event.split('/');
    const detail =
      result === 'revoked' ? ' · недействительна' : result === 'deactivated' ? ' · без привязки' : '';
    return (labels[action] ?? action) + detail;
  }
  async copy() {
    try {
      await navigator.clipboard.writeText(this.issued!.key);
      this.copied.set(true);
    } catch {
      this.error.set('Выделите ключ и скопируйте вручную.');
    }
  }
  save() {
    const name = this.name.trim();
    if (
      (!name && (!this.selected || this.selected.name !== null)) ||
      name.length > 160 ||
      /[\x00-\x1f\x7f-\x9f]/.test(name)
    ) {
      this.error.set('Укажите название лицензии от 1 до 160 символов.');
      return;
    }
    const maxUsers = this.limit;
    const expires = this.forever ? null : Math.floor(new Date(this.until).getTime() / 1000);
    if (!maxUsers || !Number.isInteger(maxUsers) || maxUsers < 1 || maxUsers > 2147483647) {
      this.error.set('Укажите целое число пользователей от 1 до 2 147 483 647.');
      return;
    }
    if (
      expires !== null &&
      expires !== this.selected?.expires &&
      (!Number.isFinite(expires) || expires <= Date.now() / 1000)
    ) {
      this.error.set('Укажите будущие дату и время.');
      return;
    }
    const limits = { maxUsers, expires };
    if (this.selected) return this.mutate('edit', limits, name || undefined);
    return this.run(async () => {
      this.issued = await this.post<{ number: number; key: string }>('licenses', { name, ...limits });
      this.go('key');
      this.clear();
      await this.load();
    });
  }
  mutate(action: Action | 'edit', limits?: object, name?: string) {
    const row = this.selected!;
    return this.run(async () => {
      await this.post('licenses/' + row.id + '/' + action, { revision: row.revision, name, limits });
      this.close();
      await this.load();
      const result = {
        edit: 'изменения сохранены',
        revoke: 'лицензия отозвана',
        restore: 'отзыв снят',
        release: 'привязка освобождена',
      };
      this.notice.set('№ ' + row.id + ' — ' + result[action] + '.');
    });
  }
}
