import { inject, Injectable, signal, computed } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { Workspace, Matter, Match, Role } from './model';
type Update = Partial<Workspace> & {
  ready?: boolean;
  delta?: boolean;
  ack?: string;
  removedPrograms?: number[];
  casePatch?: Partial<Matter> & { id: number; base: number };
};

function merge<T extends { id: number; version?: number; revision?: number }>(
  rows: T[],
  changes?: T[],
  removed?: number[],
) {
  if (!changes && !removed) return rows;
  const items = new Map(rows.map((r) => [r.id, r]));
  for (const item of changes ?? []) {
    const old = items.get(item.id);
    if (!old || (item.version ?? item.revision ?? 0) >= (old.version ?? old.revision ?? 0))
      items.set(item.id, item);
  }
  for (const id of removed ?? []) items.delete(id);
  return Array.from(items.values());
}

function delivered(cursor?: string, incoming?: string) {
  if (!cursor || !incoming) return false;
  const pos = cursor.lastIndexOf('-');
  return (
    cursor.slice(0, pos) === incoming.slice(0, pos) &&
    Number(cursor.slice(pos + 1)) >= Number(incoming.slice(pos + 1))
  );
}

export interface AddPerson {
  role: Role;
  query: string;
  select: (id: number) => void;
}
@Injectable({ providedIn: 'root' })
export class Store {
  private http = inject(HttpClient);
  state = signal<Workspace | null>(null);
  data = computed(() => this.state()!);
  adding = signal<AddPerson | null>(null);
  busy = signal(false);
  connected = signal(false);
  private socket?: WebSocket;
  private pending = false;

  expired = signal(false);
  expiring = signal(false);
  private warningTimer?: number;
  private expiryTimer?: number;
  private timeout = 0;

  private stopTimers() {
    window.clearTimeout(this.warningTimer);
    window.clearTimeout(this.expiryTimer);
    this.expiring.set(false);
  }

  activity(seconds?: number) {
    if (!this.state()) return;
    if (seconds !== undefined) this.timeout = seconds * 1000;
    this.stopTimers();
    if (this.timeout <= 0) return;
    this.warningTimer = window.setTimeout(() => this.expiring.set(true),
      this.timeout - Math.min(300_000, this.timeout / 2));
    // Another tab may have extended the same server session.
    this.expiryTimer = window.setTimeout(() => this.verifySession(), this.timeout + 1000);
  }

  private async verifySession() {
    if (!this.state()) return;
    if (this.busy()) {
      this.expiryTimer = window.setTimeout(() => this.verifySession(), 1000);
      return;
    }
    const current = this.expiryTimer;
    const result = await this.request('workspace', {}, true);
    if (!result && current === this.expiryTimer) this.expire();
  }

  expire() {
    if (!this.state()) return;
    this.disconnect();
    this.clear();
    this.adding.set(null);
    this.state.set(null);
    this.expired.set(true);
  }

  private retry = 500;
  private refresh() {
    if (!this.state()?.live) return;
    if (this.busy()) {
      this.pending = true;
      return;
    }
    void this.request('workspace', {}, true);
  }
  private apply(update: Update) {
    const current = this.state();
    if (!update.delta && !update.ready) {
      if (
        current?.cursor &&
        delivered(current.cursor, update.cursor) &&
        current.cursor !== update.cursor
      )
        return current;
      this.state.set(update as Workspace);
      return update as Workspace;
    }
    if (!current) return;
    if (update.ready || delivered(current.cursor, update.cursor ?? update.ack)) {
      if (update.me) this.state.set({ ...current, me: update.me });
      return this.state()!;
    }
    const next: Workspace = {
      ...current,
      me: update.me ?? current.me,
      cursor: update.cursor ?? current.cursor,
      users: merge(current.users, update.users),
      cases: merge(current.cases, update.cases),
      people: merge(current.people, update.people),
      rules: merge(current.rules, update.rules),
      programs: merge(current.programs, update.programs, update.removedPrograms),
      license: update.license ?? current.license,
      llm: update.llm ?? current.llm,
      policy: update.policy ?? current.policy,
      custom: update.custom ?? current.custom,
    };
    if (update.casePatch) {
      const { base, offers, checks, ...fields } = update.casePatch;
      const i = next.cases.findIndex((m) => m.id === fields.id);
      const old = next.cases[i];
      if (!old || (old.version ?? 0) < base) {
        this.refresh();
        return;
      }
      if (old.version === base) {
        const item = { ...old, ...fields, offers: merge(old.offers, offers) };
        if (checks) item.checks = [...checks, ...old.checks];
        for (const key of Object.keys(fields) as (keyof Matter)[])
          if (item[key] === null) delete item[key];
        next.cases = next.cases.slice();
        next.cases[i] = item;
      }
    }
    this.state.set(next);
    return next;
  }
  private connect() {
    if (this.socket || !this.state()?.live) return;
    const url = new URL('/api/events', location.href);
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const cursor = this.state()?.cursor;
    if (cursor) url.searchParams.set('cursor', cursor);
    const socket = (this.socket = new WebSocket(url));
    socket.onmessage = (event) => {
      if (socket !== this.socket) return;
      this.retry = 500;
      this.connected.set(true);
      this.apply(JSON.parse(event.data) as Update);
    };
    socket.onclose = (event) => {
      if (socket !== this.socket) return;
      this.socket = undefined;
      this.connected.set(false);
      if (event.code === 4001) {
        this.expire();
        return;
      }
      if (this.state()?.live)
        setTimeout(() => {
          this.connect();
        }, this.retry);
      this.retry = Math.min(30000, this.retry * 2);
    };
  }
  private disconnect() {
    this.stopTimers();
    this.timeout = 0;
    this.socket?.close();
    this.socket = undefined;
    this.connected.set(false);
    this.pending = false;
  }
  error = signal('');
  note = signal('');
  matches = signal<Match[]>([]);
  related = signal<Matter[]>([]);
  name = (id: number) => this.state()?.people.find((p) => p.id === id)?.name ?? '—';
  clear() {
    this.error.set('');
    this.note.set('');
    this.matches.set([]);
    this.related.set([]);
  }
  async request(path = 'workspace', payload: unknown = {}, silent = false) {
    if (this.busy()) return;
    if (!silent) this.clear();
    this.busy.set(true);
    try {
      const w = await firstValueFrom(
        path === 'workspace'
          ? this.http.get<Update>('/api/workspace')
          : this.http.post<Update>('/api/' + path, payload),
      );
      if (path === 'auth/logout') {
        this.disconnect();
        this.state.set(null);
        return;
      }
      if (this.expired() && path !== 'auth/login') return;
      const next = this.apply(w);
      this.activity(w.sessionSeconds);
      this.connect();
      if (w.signed === false)
        this.error.set('Договор не подписан. При повторной проверке обнаружен конфликт.');
      return (
        next && {
          ...next,
          signed: w.signed,
          createdCaseId: w.createdCaseId,
          savedPersonId: w.savedPersonId,
          savedProgramId: w.savedProgramId,
        }
      );
    } catch (e) {
      const err = e as HttpErrorResponse;
      if (path !== 'workspace' && err.status === 409 && !err.error?.details && this.state()?.live)
        this.pending = true;
      if (err.status === 401 && this.state()) {
        this.expire();
        return;
      }
      if (err.status === 409 && Array.isArray(err.error?.details)) {
        if (path === 'persons') this.matches.set(err.error.details);
        if (path === 'cases') this.related.set(err.error.details);
      }
      if (!silent || err.status === 401 || err.status === 0)
        this.error.set(
          err.error?.message ||
            (
              {
                0: 'Нет связи с сервером',
                403: 'Доступ запрещён',
                423: 'Требуется активация лицензии',
              } as Record<number, string>
            )[err.status] ||
            'Не удалось выполнить запрос. Повторите попытку.',
        );
    } finally {
      this.busy.set(false);
      if (this.pending) {
        this.pending = false;
        this.refresh();
      }
    }
    return undefined;
  }
}
