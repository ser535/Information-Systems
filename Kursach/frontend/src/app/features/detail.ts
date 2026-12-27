import { Draft, DraftBar } from '../shared/draft';
import { Sorting, SortHeader } from '../shared/controls';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Store } from '../core/store';
import { Matter, Offer, statuses, offerStates, results, open } from '../core/model';
import { Modal, Picker, Rub } from '../shared/ui';
import { CaseForm } from './cases';
@Component({
  imports: [DraftBar, SortHeader, FormsModule, DatePipe, RouterLink, Modal, Picker, Rub, CaseForm],
  templateUrl: './detail.html',
})
export class Detail {
  sort = new Sorting<import("../core/model").Offer>([
    o => this.s.name(o.agent),
    o => o.amount,
    o => o.commission,
    o => o.profit,
    o => o.signed ? (o.status === 'closed' ? 'Завершено' : 'Договор подписан') : this.offerStates[o.status]
  ]);
  route = inject(ActivatedRoute);
  s = inject(Store);
  open = open;
  results = results;
  statuses = statuses;
  offerStates = offerStates;
  mode = signal('');
  version?: number;
  offerId = 0;
  agent = 0;
  amount: number | null = null;
  commission: number | null = null;
  manual = false;
  reason = '';
  decision = '';
  // Localize the original imported message only. Rules and audit history keep the original text.
  checkReason(reason: string) {
    return reason === 'No conflicts found at the time of check (test data)'
      ? 'На момент проверки конфликтов не обнаружено.'
      : reason;
  }
  get current() {
    return this.s.data().cases.find((m) => m.id === Number(this.route.snapshot.params['id']));
  }
  get heading() {
    return (
      {
        review: 'Ручная проверка',
        sign: 'Подписать договор?',
        close: 'Закрыть дело?',
        cancel: 'Отменить дело?',
        restore: 'Вернуть дело в работу?',
        offer: this.offerId ? 'Условия предложения' : 'Новое предложение',
      } as Record<string, string>
    )[this.mode()];
  }
  get percent() {
    return this.s.data().people.find((p) => p.id === this.agent)?.percent ?? 0;
  }
  get over() {
    return (
      this.commission != null &&
      this.amount != null &&
      this.commission >
        Math.round(this.amount * (this.s.data().custom ? 100 : this.s.data().policy.max)) / 100
    );
  }
  recalc() {
    if (!this.manual)
      this.commission =
        this.agent && this.amount != null ? Math.round(this.amount * this.percent) / 100 : null;
  }
  local?: Draft<ReturnType<Detail['snapshot']>>;
  snapshot() {
    return { agent: this.agent, amount: this.amount, commission: this.commission,
      manual: this.manual, reason: this.reason, decision: this.decision, version: this.version };
  }
  show(action: string, o?: Offer) {
    this.s.clear();
    this.version = this.current?.version;
    this.mode.set(action);
    this.offerId = o?.id || 0;
    this.agent = o?.agent || 0;
    this.amount = o?.amount ?? null;
    this.commission = o?.commission ?? null;
    this.manual = !!o;
    this.reason = '';
    this.decision = '';
    this.local = action === 'offer' || action === 'review'
      ? new Draft(this.s, action + ':' + this.current?.id + ':' + this.offerId,
          () => this.snapshot(), data => {
            this.agent = data.agent;
            this.amount = data.amount;
            this.commission = data.commission;
            this.manual = data.manual;
            this.reason = data.reason;
            this.decision = data.decision;
            this.version = data.version;
          })
      : undefined;
  }
  hide() {
    this.s.clear();
    this.mode.set('');
  }
  async perform(m: Matter, action: string, id = this.offerId) {
    const w = await this.s.request('cases/' + action, {
      caseId: m.id,
      version: this.mode() ? this.version : m.version,
      id,
      ...(action === 'review'
        ? { reason: this.reason.trim(), conflict: this.decision === 'blocked' }
        : action === 'offer'
          ? { agent: this.agent, amount: this.amount, commission: this.commission }
          : {}),
    });
    if (w) {
      if (action === 'offer' || action === 'review') this.local?.finish();
      this.mode.set('');
      if (w.signed) this.s.note.set('Договор подписан');
    } else if (action === 'sign' && this.s.state()) {
      this.mode.set('');
      await this.s.request('workspace', {}, true);
    }
  }
}
