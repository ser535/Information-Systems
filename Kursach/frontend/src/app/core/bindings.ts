import type { Program, Block, Condition, Scope } from './program.ts';
// Stable keys for definition JSONB. Only an allowlisted binding can enter the interpreter.
export const sources: Record<string, string> = {
  caseAge: 'case.age_days',
  clientName: 'client.name',
  opponentName: 'opponent.name',
  agentName: 'agent.name',
  clientInn: 'client.inn',
  opponentInn: 'opponent.inn',
  agentInn: 'agent.inn',
  agentContact: 'agent.has_contact',
  opponentContact: 'opponent.has_contact',
  checkAge: 'check.age_days',
  author: 'check.author_name',
  client: 'cases.client_id',
  opponent: 'cases.opponent_id',
  description: 'cases.description',
  status: 'cases.status',
  clientKind: 'client.person_kind',
  opponentKind: 'opponent.person_kind',
  agentKind: 'agent.person_kind',
  clientContact: 'client.has_contact',
  result: 'latest_check.result',
  offerCount: 'case.lead_count',
  checkCount: 'case.check_count',
  offerState: 'leads.status',
  agent: 'leads.agent_id',
  amount: 'leads.amount',
  commission: 'leads.commission',
  rate: 'agents.commission_default',
  profit: 'lead.net_profit',
  margin: 'lead.margin_percent',
  percent: 'lead.commission_percent',
  verdict: 'conflict_checks.result',
  reason: 'conflict_checks.reason',
};
export const targets: Record<string, string> = {
  lockParties: 'case.deny_parties',
  lockCancel: 'case.deny_cancel',
  lockNew: 'case.deny_new_lead',
  lockPrice: 'offer.deny_finance',
  minAmount: 'offer.min_amount',
  max: 'commission.max_percent',
  days: 'priority.days',
  years: 'conflict.archive_years',
  floor: 'offer.min_net_profit',
  minMargin: 'offer.min_margin_percent',
  deny: 'contract.deny_reason',
  note: 'ui.manager_note',
};
const collections: Record<string, string> = {
  offers: 'leads.case_id',
  checks: 'conflict_checks.case_id',
};
function lookup(map: Record<string, string>, key: string, decode: boolean) {
  const result = decode
    ? Object.keys(map).find((k) => map[k] === key)
    : Object.hasOwn(map, key)
      ? map[key]
      : undefined;
  if (!result) throw new Error('Неизвестная привязка правила');
  return result;
}
function convert(items: Block[], decode: boolean, depth = 0): Block[] {
  if (depth > 32 || !Array.isArray(items)) throw new Error('Некорректная структура');
  const field = (k: string) => lookup(sources, k, decode);
  return items.map((b) => {
    if (b.kind === 'set')
      return {
        kind: 'set',
        key: lookup(targets, b.key, decode),
        value: b.value,
        ...(b.from !== undefined ? { from: field(b.from) } : {}),
      };
    if (b.kind === 'if')
      return {
        kind: 'if',
        mode: b.mode,
        tests: b.tests.map(
          (t) =>
            ({
              field: field(t.field),
              op: t.op,
              ...(t.rhs ? { rhs: field(t.rhs), ...(decode ? { value: 0 } : {}) } : { value: t.value }),
            }) as Condition,
        ),
        body: convert(b.body, decode, depth + 1),
        otherwise: convert(b.otherwise, decode, depth + 1),
      };
    return {
      kind: lookup(collections, b.kind, decode) as Exclude<Scope, 'case' | 'both'>,
      body: convert(b.body, decode, depth + 1),
    };
  });
}
export function encode(p: Program) {
  return {
    ruleType: 'case_policy',
    name: p.name.trim(),
    definition: { schema: 1, root: 'cases', priority: p.priority, blocks: convert(p.blocks, false) },
  };
}
export function decode(row: ReturnType<typeof encode>, id: number): Program {
  if (row.ruleType !== 'case_policy' || row.definition.schema !== 1 || row.definition.root !== 'cases')
    throw new Error('Формат правила не поддерживается');
  return {
    id,
    name: row.name.trim(),
    priority: row.definition.priority,
    blocks: convert(row.definition.blocks, true),
  };
}

export function pack(entries: import('./program.ts').Entry[]) {
  return entries.map(({ draft, published, ...meta }) => ({
    ...meta,
    draft: draft && encode(draft),
    published: published && encode(published),
  }));
}
export function unpack(rows: ReturnType<typeof pack>) {
  return rows.map(({ draft, published, ...meta }) => ({
    ...meta,
    draft: draft && decode(draft, meta.id),
    published: published && decode(published, meta.id),
  }));
}
