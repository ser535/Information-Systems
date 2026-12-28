import { Component, OnDestroy, output, signal } from '@angular/core';
import { DatePipe } from '@angular/common';

import type { License } from './admin';

interface RequestEntry {
  updated?: License;
  id: number;
  at: number;
  action: string;
  license: number | null;
  name: string | null;
  status: number;
  result: string;
}

@Component({
  selector: 'lf-request-log',
  imports: [DatePipe],
  templateUrl: './request-log.html',
})
export class RequestLog implements OnDestroy {
  expired = output<void>();
  updated = output<License>();
  entries = signal<RequestEntry[]>([]);
  connected = signal(false);
  actions: Record<string, string> = {
    first: 'Первая активация',
    activate: 'Активация',
    sync: 'Синхронизация',
    deactivate: 'Деактивация',
  };
  results: Record<string, string> = {
    pending: 'Запрос получен',
    active: 'Активна',
    revoked: 'Отозвана или истекла',
    deactivated: 'Без привязки',
    post_required: 'Ожидается POST',
    json_required: 'Ожидается JSON',
    invalid_size: 'Неверный размер',
    invalid_request: 'Некорректный запрос',
    invalid_signature: 'Неверная подпись',
    clock_skew: 'Расхождение времени',
    replayed_request: 'Повтор запроса',
    invalid_license: 'Ключ не найден',
    unknown_installation: 'Установка неизвестна',
    already_bound: 'Уже привязана',
    unavailable: 'База недоступна',
    server_error: 'Ошибка сервера',
  };

  private socket?: WebSocket;
  private retry?: number;
  private delay = 1000;

  constructor() {
    this.connect();
  }

  private connect() {
    const url = new URL('/api/admin/requests', location.href);
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const socket = new WebSocket(url);
    this.socket = socket;
    socket.onmessage = ({ data }) => {
      const entry: RequestEntry | RequestEntry[] = JSON.parse(data);
      if (Array.isArray(entry)) {
        this.entries.set(entry);
        this.connected.set(true);
        this.delay = 1000;
      } else {
        if (entry.updated) this.updated.emit(entry.updated);
        this.entries.update((rows) =>
          [entry, ...rows.filter((row) => row.id !== entry.id)].slice(0, 100),
        );
      }
    };
    socket.onclose = async ({ code }) => {
      this.connected.set(false);
      if (code === 4001) return this.expired.emit();
      // A server restart can invalidate the session before the upgrade is accepted.
      if (code === 1006) {
        try {
          const response = await fetch('/api/admin/session');
          if (this.socket !== socket) return;
          if (response.ok && !(await response.json()).authenticated) return this.expired.emit();
        } catch {
          /* Reconnect when the local server is reachable. */
        }
      }
      if (this.socket !== socket) return;
      this.retry = window.setTimeout(() => this.connect(), this.delay);
      this.delay = Math.min(30000, this.delay * 2);
    };
  }

  ngOnDestroy() {
    window.clearTimeout(this.retry);
    if (this.socket) {
      this.socket.onclose = null;
      this.socket.close();
      this.socket = undefined;
    }
  }
}
