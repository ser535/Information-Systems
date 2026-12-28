import { Draft, DraftBar } from '../shared/draft';
import { Secret } from '../shared/controls';
import { Sorting, SortHeader } from '../shared/controls';
import { ActivatedRoute } from '@angular/router';
import { Builder } from './rules/builder';
import { Component, inject, signal, viewChild, HostListener } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { Store } from '../core/store';
import { types, Rule, User, Settings } from '../core/model';
import { Modal } from '../shared/ui';
@Component({
  selector: 'lf-admin',
  imports: [DraftBar, Secret, SortHeader, FormsModule, DatePipe, Modal, Builder],
  templateUrl: './admin.html',
})
export class Admin {
  sort = new Sorting<import("../core/model").User>([
    u => u.name,
    u => Number(!u.admin),
    u => Number(!u.active)
  ]);
  s = inject(Store);
  builder = viewChild(Builder);
  leave() {
    return (
      !this.builder()?.unsafe ||
      window.confirm('В конструкторе есть несохранённые изменения. Выйти без сохранения?')
    );
  }
  @HostListener('window:beforeunload', ['$event'])
  unload(event: BeforeUnloadEvent) {
    if (this.builder()?.unsafe) event.preventDefault();
  }
  tabs = ['Сотрудники', 'Правила', 'Интеграции', 'Лицензия'];
  tab = this.s.data().license.valid
    ? inject(ActivatedRoute).snapshot.queryParamMap.get('tab') === 'rules'
      ? this.tabs[1]
      : this.tabs[0]
    : this.tabs[3];
  user = signal<User | null>(null);
  password = '';
  rule = signal<Rule | null>(null);
  disable = signal<Rule | null>(null);
  types = types;
  keys = Object.keys(types) as Rule['type'][];
  units = {
    days: 'Срок в днях (1–3650)',
    years: 'Глубина архива в годах (0–100)',
    max: 'Максимум в процентах (0–100)',
  };
  defaults = { days: 90, years: 5, max: 30 };
  help = {
    days: 'Срок отсчитывается от активации предложения. При сокращении срока приоритет может перейти другому агенту.',
    years: 'Ноль — только действующие дела. Иначе учитываются и закрытые дела за выбранное число лет.',
    max: 'Предложения сверх лимита нельзя подписать. Условия подписанных договоров сохраняются.',
  };
  llm: Settings = { ...this.s.data().llm! };
  token = '';
  key = '';
  select(t: string) {
    if (t !== this.tab && !this.leave()) return;
    this.close();
    this.tab = t;
    this.token = '';
    this.key = '';
    this.llm = { ...this.s.data().llm! };
  }
  close() {
    this.s.clear();
    this.password = '';
    this.user.set(null);
    this.rule.set(null);
    this.disable.set(null);
  }
  staffDraft?: Draft<{ name: string; login: string }>;
  ruleDraft!: Draft<{ name: string; value: number }>;
  editUser(u?: User) {
    this.close();
    this.user.set(u ? { ...u } : { id: 0, name: '', login: '', admin: false, active: true });
    const person = this.user()!;
    this.staffDraft = u ? undefined : new Draft(this.s, 'staff:new',
      () => ({ name: person.name, login: person.login }),
      data => { person.name = data.name; person.login = data.login; });
  }
  async saveUser(u: User) {
    if (await this.s.request('admin/users', { ...u, password: this.password })) {
      this.staffDraft?.finish();
      this.close();
      this.s.note.set('Доступ сохранён');
    }
  }
  active(t: Rule['type']) {
    return this.s.data().rules.find((r) => r.type === t && r.active);
  }
  format(t: Rule['type'], v: number) {
    return t === 'max'
      ? v + ' %'
      : t === 'days'
        ? v + ' дн.'
        : v
          ? 'Архив за ' + v + ' г.'
          : 'Только действующие';
  }
  editRule(t: Rule['type']) {
    this.close();
    this.rule.set({
      id: 0,
      name: this.active(t)?.name || types[t],
      value: this.s.data().policy[t],
      type: t,
      active: true,
    });
    const rule = this.rule()!;
    this.ruleDraft = new Draft(this.s, 'policy:' + t,
      () => ({ name: rule.name, value: rule.value }),
      data => { rule.name = data.name; rule.value = data.value; });
  }
  async saveRule(r: Rule) {
    if (await this.s.request('admin/rules', r)) {
      this.ruleDraft.finish();
      this.close();
      this.s.note.set('Правила обновлены');
    }
  }
  async expire() {
    if (await this.s.request('admin/expire')) this.s.note.set('Сроки приоритетов проверены');
  }
  get savedGigaChat() {
    const saved = this.s.data().llm;
    return (
      saved?.active &&
      saved.configured &&
      saved.provider.toLowerCase() === 'gigachat' &&
      !this.token &&
      this.llm.active &&
      this.llm.provider === saved.provider &&
      this.llm.model === saved.model &&
      this.llm.url === saved.url
    );
  }
  async checkLLM() {
    if (await this.s.request('admin/llm/check')) this.s.note.set('GigaChat ответил на запрос');
  }
  async saveLLM() {
    const w = await this.s.request('admin/llm', { ...this.llm, token: this.token });
    if (w) {
      this.token = '';
      this.llm = { ...w.llm! };
      this.s.note.set('Настройки сохранены');
    }
  }
  get activeUsers() {
    return this.s.data().users.filter(u => u.active).length;
  }
  async license(op: string) {
    if (op === 'deactivate' && !window.confirm('Освободить лицензию для переноса? Работа с делами остановится до новой активации. Данные сохранятся.')) return;
    if (await this.s.request('admin/' + op, op === 'license' ? { key: this.key.trim() } : {})) {
      this.key = '';
      this.s.note.set(op === 'deactivate' ? 'Лицензия освобождена' :
        !this.s.data().license.valid ? 'Лицензия недействительна' :
        op === 'license' ? 'Лицензия активирована' : 'Состояние лицензии обновлено');
    }
  }
}
