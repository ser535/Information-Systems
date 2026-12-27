import { Draft, DraftBar, prefix } from '../../shared/draft';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { encode } from '../../core/bindings';
import { Component, inject } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Store } from '../../core/store';
import { Modal } from '../../shared/ui';
import { open } from '../../core/model';
import {
  actions,
  active,
  available,
  compatible,
  nested,
  comparisons,
  fields,
  operators,
  evaluate,
  restriction,
  validate,
  Block,
  Program,
  Entry,
  Condition,
  Scope,
  Action,
  Branch,
  Value,
} from '../../core/program';
type Tool = Block['kind'];
interface Target {
  list: Block[];
  scope: Scope;
}
interface Drag {
  tool: Tool;
  source?: Block[];
  block?: Block;
}
const when = (field: string, op: string, value: Value, body: Block[]): Branch => ({
  kind: 'if',
  mode: 'all',
  tests: [{ field, op, value }],
  body,
  otherwise: [],
});
const set = (key: string, value = actions[key].initial): Action => ({ kind: 'set', key, value });
const each = (body: Block[]): Block => ({ kind: 'offers', body });
const template = (name: string, blocks: Block[]): Program => ({ id: 0, name, priority: 10, blocks });
@Component({
  selector: 'lf-builder',
  imports: [DraftBar, DatePipe, NgTemplateOutlet, FormsModule, Modal],
  templateUrl: './builder.html',
  styleUrl: './builder.scss',
})
export class Builder {
  s = inject(Store);

  get json() {
    return !this.doc || this.error ? '' : JSON.stringify(encode(this.doc), null, 2);
  }

  nested = nested;
  fields = fields;
  actions = actions;
  ops = comparisons;
  operators = operators;
  keys = Object.keys;
  palette: { kind: Tool; title: string; description: string }[] = [
    { kind: 'if', title: 'Если / иначе', description: 'Проверить условия' },
    { kind: 'offers', title: 'Для каждого предложения', description: 'Перебрать предложения дела' },
    { kind: 'checks', title: 'Для каждой проверки', description: 'Просмотреть историю' },
    { kind: 'set', title: 'Действие', description: 'Задать параметр или запрет' },
  ];
  examples = [
    template('Крупные сделки', [each([when('amount', 'ge', 30000, [set('max', 15), set('days', 60)])])]),
    template('Расширенная проверка', [
      when('opponentKind', 'eq', 'company', [
        set('years', 10),
        set('note', 'Проверьте связи юридического лица'),
      ]),
    ]),
    template('История конфликтов', [
      {
        kind: 'checks',
        body: [
          when('verdict', 'eq', 'blocked', [
            set('note', 'В истории дела был конфликт. Изучите результаты проверки.'),
          ]),
        ],
      },
    ]),
    template('Ставка агента + 2 п. п.', [each([{ kind: 'set', key: 'max', from: 'rate', value: 2 }])]),
    template('Низкая маржа', [
      each([when('margin', 'lt', 80, [set('deny', 'Маржа ниже 80%. Уточните условия предложения.')])]),
    ]),
  ];
  doc?: Program;
  version = 0;
  saved = '';
  target?: Target;
  drag?: Drag;
  hovered?: Block[] | Block;
  hint = '';
  history: Program[] = [];
  future: Program[] = [];
  sample = 0;
  warning = '';
  confirm?: { title: string; text: string; accept: () => void };
  get entries() {
    return [...this.s.data().programs].sort(
      (a, b) => this.definition(b).priority - this.definition(a).priority || b.id - a.id,
    );
  }
  definition(e: Entry) {
    return (e.draft ?? e.published)!;
  }
  get dirty() {
    return !!this.doc && JSON.stringify(this.doc) !== this.saved;
  }
  get error() {
    return this.doc ? validate(this.doc, this.s.data().people) : '';
  }
  get cases() {
    return this.s.data().cases.filter(open);
  }

  get preview() {
    if (!this.doc || this.error) return;
    const w = this.s.data(),
      doc = this.doc;
    const current = active(w.programs),
      proposed = active(w.programs, doc);
    const previews = this.cases.map((m) => {
      const result = evaluate(m, w.people, w.policy, proposed);
      const before = evaluate(m, w.people, w.policy, current);
      const hits = result.hits.filter((h) => h.program === doc.id);
      const rows = m.offers
        .filter((o) => !o.signed && !['expired', 'cancelled', 'closed'].includes(o.status))
        .map((o) => {
          const l = result.offers.get(o.id)!;
          return {
            o,
            l,
            previous: before.offers.get(o.id)!,
            stop: restriction(l, o),
            expires:
              o.status === 'active' && o.activated && o.activated + l.days * 86400000 <= Date.now(),
          };
        });
      const changed =
        JSON.stringify([rows.map((r) => r.l), result.base]) !==
        JSON.stringify([rows.map((r) => before.offers.get(r.o.id)), before.base]);
      return { m, result, hits, rows, changed, previous: before.base };
    });
    return {
      overflow: previews.some((i) => i.result.overflow),
      match: previews.filter((i) => i.hits.length).length,
      changes: previews.filter((i) => i.changed).length,
      expires: previews.filter((i) => i.rows.some((r) => r.expires)).length,
      selected:
        previews.find((i) => i.m.id === this.sample) ??
        previews.find((i) => i.hits.length) ??
        previews[0],
      cases: previews,
    };
  }
  local!: Draft<{ doc: Program; version: number }>;
  copies = this.readCopies();
  readCopies() {
    const items: { slot: string; doc: Program; version: number }[] = [];
    const base = prefix(this.s);
    try {
      for (const key of Object.keys(localStorage)) {
        if (!key.startsWith(base + 'program:')) continue;
        const data = JSON.parse(localStorage.getItem(key)!);
        if (Array.isArray(data?.doc?.blocks))
          items.push({ slot: key.slice(base.length), doc: data.doc, version: data.version });
      }
    } catch { /* The editor reports storage failures. */ }
    return items;
  }
  get unsafe() {
    this.local?.write();
    return this.dirty && this.local.failed;
  }
  resume(slot: string, doc: Program, version: number) {
    const entry = this.entries.find(e => e.id === doc.id);
    this.start(entry ? this.definition(entry) : template('', []), entry?.version ?? version, slot);
  }
  saveDraft() {
    if (!this.error) return this.submit('save');
    this.local.write(true);
    if (!this.local.failed) this.close();
  }
  start(p = template('', []), version = 0, slot = 'program:' + (p.id || crypto.randomUUID())) {
    this.s.clear();
    this.doc = structuredClone(p);
    this.version = version;
    this.saved = p.id ? JSON.stringify(p) : '';
    this.local = new Draft(this.s, slot,
      () => ({ doc: this.doc!, version: this.version }),
      data => {
        this.doc = data.doc;
        this.version = data.version;
        this.history = [];
        this.future = [];
        this.resetTarget();
      });
    this.sample = 0;
    this.history = [];
    this.future = [];
    this.resetTarget();
    window.scrollTo(0, 0);
  }
  resetTarget() {
    this.target = this.doc ? { list: this.doc.blocks, scope: 'case' } : undefined;
    this.warning = '';
    this.endDrag();
  }
  select(list: Block[], scope: Scope) {
    this.target = { list, scope };
    this.warning = '';
  }
  close() {
    this.copies = this.readCopies();
    this.doc = undefined;
    this.resetTarget();
    this.s.clear();
  }
  cancel() {
    if (this.unsafe)
      this.ask('Закрыть редактор?', 'Несохранённые изменения будут потеряны.', () => this.close());
    else this.close();
  }
  ask(title: string, text: string, accept: () => void) {
    this.confirm = { title, text, accept };
  }
  proceed() {
    const c = this.confirm;
    this.confirm = undefined;
    c?.accept();
  }
  change(fn: () => void) {
    if (!this.doc || this.s.busy()) return;
    this.history.push(structuredClone(this.doc));
    if (this.history.length > 50) this.history.shift();
    this.future = [];
    this.s.clear();
    this.warning = '';
    fn();
  }
  undo(redo = false) {
    const from = redo ? this.future : this.history,
      to = redo ? this.history : this.future;
    if (!from.length || !this.doc) return;
    to.push(this.doc);
    this.doc = from.pop();
    this.resetTarget();
  }
  patch(obj: object, changes: object) {
    this.change(() => Object.assign(obj, changes));
  }
  remove(list: Block[], i: number) {
    this.change(() => list.splice(i, 1));
    this.resetTarget();
  }
  move(list: Block[], i: number, step: number) {
    this.change(() => list.splice(i + step, 0, ...list.splice(i, 1)));
  }
  copy(list: Block[], i: number) {
    this.change(() => list.splice(i + 1, 0, structuredClone(list[i])));
  }
  addTest(b: Branch, scope: Scope) {
    this.change(() => b.tests.push(this.initial(scope)));
  }
  removeTest(b: Branch, i: number) {
    this.change(() => b.tests.splice(i, 1));
  }
  fieldKeys(scope: Scope) {
    return Object.keys(fields).filter((k) => available(k, scope));
  }
  operands(key: string, scope: Scope) {
    return ['%', '₽'].includes(actions[key].unit ?? '')
      ? this.fieldKeys(scope).filter((k) => fields[k].unit === actions[key].unit)
      : [];
  }
  actionKeys(scope: Scope) {
    return Object.keys(actions);
  }
  alternatives(t: Condition, scope: Scope) {
    return this.fieldKeys(scope).filter((k) => compatible(fields[t.field], fields[k]));
  }
  toggleComparison(t: Condition, scope: Scope) {
    const f = fields[t.field];
    if (!t.rhs) {
      const keys = this.alternatives(t, scope);
      const rhs =
        keys.find((k) => k !== t.field && fields[k].unit === f.unit) ??
        keys.find((k) => k !== t.field) ??
        t.field;
      this.patch(t, { rhs });
      return;
    }
    // A saved field comparison carries no literal. The decoder uses 0 as a placeholder.
    let value = t.value;
    if (value === 0 && !f.unit && !f.role) value = f.choices ? Object.keys(f.choices)[0] : '';
    this.patch(t, { rhs: undefined, value });
  }
  people(field: string) {
    return this.s.data().people.filter((p) => p.roles.includes(fields[field].role!));
  }
  initial(scope: Scope): Condition {
    return scope === 'offers'
      ? { field: 'amount', op: 'ge', value: 30000 }
      : scope === 'checks'
        ? { field: 'verdict', op: 'eq', value: 'blocked' }
        : { field: 'clientKind', op: 'eq', value: 'company' };
  }
  field(t: Condition, key: string) {
    const f = fields[key];
    this.patch(t, {
      field: key,
      op: f.unit ? 'ge' : operators(f)[0],
      value: f.unit ? 0 : f.choices ? Object.keys(f.choices)[0] : f.role ? 0 : '',
      rhs: undefined,
    });
  }
  create(tool: Tool, scope: Scope): Block {
    return tool === 'if'
      ? { kind: 'if', mode: 'all', tests: [this.initial(scope)], body: [], otherwise: [] }
      : tool === 'set'
        ? set(scope === 'checks' ? 'note' : 'max')
        : { kind: tool, body: [] };
  }
  add(tool: Tool) {
    if (this.target) this.place({ tool }, this.target.list, this.target.scope);
  }
  place(d: Drag, list: Block[], scope: Scope, replace?: Block, wrap = false) {
    const { source, block } = d;
    const incoming = block ?? this.create(d.tool, scope);
    this.change(() => {
      if (source && block) source.splice(source.indexOf(block), 1);
      if (replace) {
        if (wrap && incoming.kind !== 'set') incoming.body.push(replace);
        // Moving a sibling may have changed the destination index.
        list.splice(list.indexOf(replace), 1, incoming);
      } else list.push(incoming);
      if (block || incoming.kind === 'set') this.select(list, scope);
      else this.select(incoming.body, incoming.kind === 'if' ? scope : nested(scope, incoming.kind));
    });
  }
  begin(e: DragEvent, tool: Tool, source?: Block[], block?: Block) {
    e.stopPropagation();
    this.drag = { tool, source, block };
    e.dataTransfer!.setData('application/x-lexflow-block', tool);
    e.dataTransfer!.effectAllowed = 'move';
  }
  contains(b: Block, list: Block[]): boolean {
    if (b.kind === 'set') return false;
    return [b.body, ...(b.kind === 'if' ? [b.otherwise] : [])].some(
      (a) => a === list || a.some((item) => this.contains(item, list)),
    );
  }
  endDrag() {
    this.drag = undefined;
    this.hovered = undefined;
    this.hint = '';
  }
  leave(e: DragEvent) {
    e.stopPropagation();
    if (!(e.currentTarget as HTMLElement).contains(e.relatedTarget as Node | null)) {
      this.hovered = undefined;
    }
  }
  intent(e: DragEvent, list: Block[], replace?: Block) {
    e.stopPropagation();
    const d = this.drag;
    if (!d) return;
    e.preventDefault();
    if (d.block && (d.block === replace || this.contains(d.block, list))) return;
    if (!replace) return 'append';
    if (e.shiftKey && !d.block && d.tool !== 'set') return 'wrap';
    return 'replace';
  }
  over(e: DragEvent, list: Block[], replace?: Block) {
    const intent = this.intent(e, list, replace);
    this.hovered = intent ? (replace ?? list) : undefined;
    if (e.dataTransfer && this.drag) e.dataTransfer.dropEffect = intent ? 'move' : 'none';
    this.hint =
      intent === 'wrap'
        ? this.drag?.tool === 'if'
          ? 'Вложить в условие'
          : 'Вложить в цикл'
        : replace?.kind === 'set'
          ? 'Заменить действие'
          : 'Заменить блок с содержимым';
  }
  drop(e: DragEvent, list: Block[], scope: Scope, replace?: Block) {
    const d = this.drag;
    const intent = this.intent(e, list, replace);
    this.endDrag();
    if (d && intent) this.place(d, list, scope, replace, intent === 'wrap');
  }
  duplicate(e: Entry) {
    const def = this.definition(e);
    this.start({ ...def, id: 0, name: (def.name + ' · копия').slice(0, 120) });
  }
  async submit(operation: string, entry?: Entry) {
    const id = entry?.id ?? this.doc!.id,
      version = entry?.version ?? this.version;
    const w = await this.s.request('admin/programs', {
      operation,
      id,
      version,
      rule: entry ? undefined : encode(this.doc!),
    });
    if (!w) return;
    if (!entry) this.local.finish();
    this.close();
    this.s.note.set(
      operation === 'save'
        ? 'Черновик сохранён'
        : operation === 'publish'
          ? 'Правило опубликовано'
          : 'Список правил обновлён',
    );
  }
  private http = inject(HttpClient);
  async publish() {
    const p = this.preview;
    if (!p || p.overflow || !this.doc) return;
    if (this.s.data().live) {
      const fingerprint = JSON.stringify(this.doc);
      this.s.busy.set(true);
      try {
        const r = await firstValueFrom(
          this.http.post<{ changed: number; expires: number }>('/api/admin/preview', {
            rule: encode(this.doc),
            id: this.doc.id,
            caseId: this.sample,
          }),
        );
        this.s.activity();
        if (JSON.stringify(this.doc) !== fingerprint) return;
        p.changes = r.changed;
        p.expires = r.expires;
      } catch (error) {
        if ((error as HttpErrorResponse).status === 401) return this.s.expire();
        this.warning = (error as HttpErrorResponse).error?.message || 'Проверка на сервере не удалась';
        return;
      } finally {
        this.s.busy.set(false);
      }
    }
    this.ask(
      'Опубликовать правило?',
      'Изменятся условия для дел — ' +
        p.changes +
        '. ' +
        (p.expires ? 'Срок приоритета агента истечёт сразу в ' + p.expires + ' делах. ' : '') +
        'Изменения вступят в силу сразу. Истёкшие приоритеты автоматически не восстановятся.',
      () => void this.submit('publish'),
    );
  }
  manage(e: Entry, operation: string) {
    const name =
      operation === 'toggle'
        ? e.enabled
          ? 'Отключить'
          : 'Включить'
        : operation === 'discard'
          ? 'Удалить черновик'
          : 'Удалить правило';
    this.ask(
      name + '?',
      this.definition(e).name +
        (operation === 'toggle'
          ? '. Будет пересчитан срок действующих приоритетов. Истёкшие приоритеты не восстанавливаются.'
          : ''),
      () => void this.submit(operation, e),
    );
  }
}
