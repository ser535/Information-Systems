import { Draft, DraftBar } from '../shared/draft';
import { Sorting, SortHeader } from '../shared/controls';
import { Component, inject, input, output, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink, ActivatedRoute } from '@angular/router';
import { Matter, statuses, open } from '../core/model';
import { Store } from '../core/store';
import { Modal, Picker } from '../shared/ui';
@Component({
  selector: 'lf-case-form',
  imports: [DraftBar, FormsModule, Modal, Picker, RouterLink],
  templateUrl: './caseform.html',
})
export class CaseForm {
  s = inject(Store);
  router = inject(Router);
  matter = input<Matter>();
  dismiss = output<void>();
  statuses = statuses;
  client = 0;
  opponent = 0;
  description = '';
  confirm = false;
  base?: Pick<Matter, 'client' | 'opponent' | 'description' | 'version' | 'status'>;
  local!: Draft<ReturnType<CaseForm['snapshot']>>;
  snapshot() {
    const m = this.base;
    return { client: this.client, opponent: this.opponent, description: this.description,
      base: m && { client: m.client, opponent: m.opponent, description: m.description,
        version: m.version, status: m.status } };
  }
  get stale() {
    return this.base?.version !== this.matter()?.version;
  }
  get changes() {
    const a = this.base,
      b = this.matter();
    if (!a || !b) return [];
    return [
      a.client !== b.client ? 'Клиент — ' + this.s.name(b.client) : '',
      a.opponent !== b.opponent ? 'Оппонент — ' + this.s.name(b.opponent) : '',
      a.description !== b.description ? 'Описание — ' + b.description : '',
      a.status !== b.status ? 'Статус — ' + statuses[b.status] : '',
    ].filter(Boolean);
  }
  reconcile(keep: boolean) {
    const a = this.base,
      b = this.matter();
    if (!a || !b) return;
    if (!keep || a.client === this.client || b.lockParties) this.client = b.client;
    if (!keep || a.opponent === this.opponent || b.lockParties) this.opponent = b.opponent;
    if (!keep || a.description === this.description) this.description = b.description;
    this.base = b;
    this.reset();
  }
  open = open;
  ngOnInit() {
    const m = this.matter();
    this.base = m;
    if (m) {
      this.client = m.client;
      this.opponent = m.opponent;
      this.description = m.description;
    }
    this.local = new Draft(this.s, 'case:' + (m?.id || 'new'), () => this.snapshot(), data => {
      this.client = data.client;
      this.opponent = data.opponent;
      this.description = data.description;
      this.base = data.base;
      this.reset();
    });
  }
  get related(): Matter[] {
    if (
      this.matter()?.lockParties ||
      (this.base?.client === this.client && this.base?.opponent === this.opponent)
    )
      return [];
    return this.s.related().length
      ? this.s.related()
      : this.s
          .data()
          .cases.filter(
            (m) =>
              m.id !== this.matter()?.id &&
              (open(m) || m.status === 'active') &&
              (m.client === this.client || m.opponent === this.opponent),
          );
  }
  reset() {
    this.confirm = false;
    this.s.clear();
  }
  close() {
    this.s.clear();
    this.dismiss.emit();
  }
  async save() {
    const w = await this.s.request('cases', {
      id: this.matter()?.id,
      version: this.base?.version,
      client: this.client,
      opponent: this.opponent,
      description: this.description,
      confirmNew: this.confirm,
    });
    if (w) {
      this.local.finish();
      const id = this.matter()?.id ?? w.createdCaseId ?? w.cases.at(-1)!.id;
      this.close();
      await this.router.navigate(['/cases', id]);
    }
  }
}
@Component({ imports: [SortHeader, RouterLink, FormsModule, DatePipe, CaseForm], templateUrl: './cases.html' })
export class Cases {
  sort = new Sorting<import("../core/model").Matter>([
    m => m.id,
    m => m.description,
    m => this.statuses[m.status],
    m => m.updated
  ]);
  s = inject(Store);
  route = inject(ActivatedRoute);
  router = inject(Router);
  home = this.route.snapshot.routeConfig?.path === '';
  query = '';
  filter = this.route.snapshot.queryParams['status'] || '';
  editing = signal(false);
  statuses = statuses;
  keys = Object.keys(statuses) as (keyof typeof statuses)[];
  get list() {
    return [...this.s.data().cases].sort((a, b) => b.updated - a.updated);
  }
  get kpis() {
    return [
      ['Всего дел', ''],
      ['Дела в работе', 'active'],
      ['На проверке', 'checking'],
      ['Конфликты', 'blocked'],
    ].map(([label, filter]) => ({
      label,
      filter,
      value: this.list.filter((m) => this.inGroup(m, filter)).length,
    }));
  }
  inGroup(m: Matter, f: string) {
    return (
      !f ||
      m.status === f ||
      (f === 'blocked' && m.status === 'checking' && m.checks[0]?.result === 'blocked')
    );
  }
  get filtered() {
    return this.home
      ? this.list.slice(0, 6)
      : this.list.filter(
          (m) =>
            this.inGroup(m, this.filter) &&
            [m.id, m.description, this.s.name(m.client), this.s.name(m.opponent)]
              .join(' ')
              .toLowerCase()
              .includes(this.query.trim().toLowerCase()),
        );
  }
  get deadlines() {
    return this.list
      .flatMap((m) => m.offers.filter((o) => o.id === m.priority).map((offer) => ({ ...m, offer })))
      .sort((a, b) => a.offer.expires! - b.offer.expires!)
      .slice(0, 4);
  }
  go(m: Matter) {
    void this.router.navigate(['/cases', m.id]);
  }
  create() {
    this.s.clear();
    this.editing.set(true);
  }
}
