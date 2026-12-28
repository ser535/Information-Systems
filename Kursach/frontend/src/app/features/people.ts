import { Draft, DraftBar } from '../shared/draft';
import { Sorting, SortHeader } from '../shared/controls';
import { kinds } from '../core/program';
import { Component, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink, ActivatedRoute } from '@angular/router';
import { AddPerson, Store } from '../core/store';
import { Person, roles, Role, emptyPerson, matches } from '../core/model';
import { Modal } from '../shared/ui';
@Component({
  selector: 'lf-people',
  imports: [DraftBar, SortHeader, FormsModule, RouterLink, Modal],
  templateUrl: './people.html',
})
export class People {
  sort = new Sorting<import("../core/model").Person>([
    p => p.name,
    p => p.phone || p.email,
    p => p.roles.map(r => this.roles[r]).join(', '),
    p => p.percent
  ]);
  readonly kinds = kinds;
  s = inject(Store);
  inline = input<AddPerson>();
  ngOnInit() {
    const request = this.inline();
    if (!request) return;
    const p = emptyPerson();
    if (/^\d{10}(\d{2})?$/.test(request.query)) {
      p.kind = request.query.length === 12 ? 'person' : 'company';
      p.inn = request.query;
    } else if (/^\d{13}$/.test(request.query)) {
      p.kind = 'company';
      p.ogrn = request.query;
    } else if (request.query.includes('@')) p.email = request.query;
    else if (/^[+0-9 ()-]{5,32}$/.test(request.query)) p.phone = request.query;
    else p.name = request.query;
    this.edit(p);
  }
  get heading() {
    const r = this.inline()?.role;
    if (this.draft()?.id) return r ? 'Выбрать запись' : 'Карточка участника';
    return r === 'client'
      ? 'Новый клиент'
      : r === 'opponent'
        ? 'Новый оппонент'
        : r === 'agent'
          ? 'Новый агент'
          : 'Новый участник';
  }
  q = inject(ActivatedRoute).snapshot.queryParams['q'] || '';
  role: Role | '' = '';
  roles = roles;
  keys = Object.keys(roles) as Role[];
  draft = signal<Person | null>(null);
  original: Role[] = [];
  confirmed = false;
  today = new Date().toLocaleDateString('sv-SE');
  get newer() {
    const d = this.draft();
    return d?.id
      ? this.s.data().people.find((p) => p.id === d.id && p.version !== d.version)
      : undefined;
  }
  local!: Draft<Person>;
  duplicate(p: Person, key: 'inn' | 'ogrn') {
    const length = key === 'ogrn' ? 13 : p.kind === 'company' ? 10 : 12;
    if (p[key]?.length !== length || (key === 'ogrn' && p.kind !== 'company')) return;
    return this.s.data().people.find(x => x.id !== p.id && x[key] === p[key]);
  }
  get hard() {
    return this.s.matches().some((x) => x.hard);
  }
  get list() {
    return this.s
      .data()
      .people.filter((p) => (!this.role || p.roles.includes(this.role)) && matches(p, this.q));
  }
  edit(p: Person = emptyPerson()) {
    this.reset();
    this.original = p.id ? [...p.roles] : [];
    const draft = structuredClone(p);
    const role = this.inline()?.role || (!p.id && this.role);
    if (role && !draft.roles.includes(role)) this.toggle(draft, role);
    this.local = new Draft(this.s, 'person:' + (p.id || this.inline()?.role || 'new'),
      () => draft, data => { Object.assign(draft, data); this.reset(); });
    this.draft.set(draft);
  }
  existing(id: number) {
    const p = this.s.data().people.find((x) => x.id === id);
    const request = this.inline();
    if (!p) return;
    if (request && p.roles.includes(request.role)) {
      this.local.finish();
      this.close();
      request.select(p.id);
      return;
    }
    this.edit(p);
  }
  related(p: Person) {
    return this.s
      .data()
      .cases.filter(
        (m) => m.client === p.id || m.opponent === p.id || m.offers.some((o) => o.agent === p.id),
      );
  }
  relation(m: import('../core/model').Matter, p: Person) {
    return [
      m.client === p.id ? 'Клиент' : '',
      m.opponent === p.id ? 'Оппонент' : '',
      ...m.offers.filter((o) => o.agent === p.id).map((o) => 'Агент · предложение № ' + o.id),
    ]
      .filter(Boolean)
      .join(', ');
  }
  toggle(p: Person, r: Role) {
    p.roles = p.roles.includes(r) ? p.roles.filter((x) => x !== r) : [...p.roles, r];
    if (r === 'agent') p.percent = p.roles.includes(r) ? 0 : null;
  }
  reset() {
    this.confirmed = false;
    this.s.clear();
  }
  close() {
    this.reset();
    this.draft.set(null);
    if (this.inline()) this.s.adding.set(null);
  }
  async save(p: Person) {
    if (this.duplicate(p, 'inn') || this.duplicate(p, 'ogrn')) return;
    const person = {
      ...p,
      name: p.name.trim(),
      email: p.email.trim(),
      phone: p.phone.trim(),
      ...(p.kind === 'person' ? { ogrn: '', shortName: '' } : { birth: '' }),
    };
    const w = await this.s.request('persons', { person, confirmNew: this.confirmed });
    if (w) {
      this.local.finish();
      const request = this.inline();
      if (request && w.savedPersonId) {
        this.close();
        request.select(w.savedPersonId);
        return;
      }
      this.close();
      this.q = '';
      this.role = '';
      this.s.note.set('Запись сохранена');
    }
  }
}
