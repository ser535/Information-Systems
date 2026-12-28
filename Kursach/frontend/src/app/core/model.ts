export const roles = { client: 'Клиент', opponent: 'Оппонент', agent: 'Агент' };
export type Role = keyof typeof roles;
export const statuses = {
  new: 'Новое',
  checking: 'На проверке',
  waiting: 'Ожидает договора',
  active: 'В работе',
  closed: 'Закрыто',
  cancelled: 'Отменено',
};
export const results = { ok: 'Конфликта нет', warning: 'Нужна проверка', blocked: 'Конфликт' };
export const offerStates = {
  checking: 'На проверке',
  waiting: 'В очереди',
  active: 'Приоритет',
  expired: 'Срок истёк',
  cancelled: 'Отменено',
  closed: 'Закрыто',
};
export interface Person {
  version?: number;
  id: number;
  kind: 'person' | 'company';
  name: string;
  shortName: string;
  inn: string;
  ogrn: string;
  birth: string;
  email: string;
  phone: string;
  address: string;
  roles: Role[];
  percent: number | null;
}
export const emptyPerson = (): Person => ({
  id: 0,
  kind: 'person',
  name: '',
  shortName: '',
  inn: '',
  ogrn: '',
  birth: '',
  email: '',
  phone: '',
  address: '',
  roles: [],
  percent: null,
});
export interface Match {
  hard: boolean;
  id: number;
  name: string;
  reason: string;
  score: number;
}
export interface Check {
  id?: number;
  at: number;
  author: string;
  result: keyof typeof results;
  reason: string;
}
export interface Offer {
  lockPrice?: string;
  restriction?: string;
  note?: string;
  limit?: number;
  id: number;
  agent: number;
  amount: number;
  commission: number;
  status: keyof typeof offerStates;
  activated?: number;
  expires?: number;
  signed?: number;
  profit: number;
  margin: number;
  eligible: boolean;
}
export interface Matter {
  version?: number;
  updatedBy?: string;
  lockParties?: string;
  lockCancel?: string;
  lockNew?: string;
  ruleNote?: string;
  id: number;
  description: string;
  client: number;
  opponent: number;
  status: keyof typeof statuses;
  created: number;
  updated: number;
  closed?: number;
  checks: Check[];
  offers: Offer[];
  best?: number;
  priority?: number;
}
export interface User {
  id: number;
  name: string;
  login: string;
  admin: boolean;
  active: boolean;
}
export const types = {
  days: 'Срок приоритета агента',
  years: 'Проверка конфликтов',
  max: 'Лимит комиссии агента',
};
export interface Rule {
  id: number;
  type: keyof typeof types;
  name: string;
  value: number;
  active: boolean;
}
export interface Settings {
  provider: string;
  url: string;
  model: string;
  active: boolean;
  configured: boolean;
}
export interface License {
  required?: boolean;
  valid: boolean;
  sync: number;
  until: number;
  local?: boolean;
  offlineHours?: number;
  maxUsers?: number;
}
export interface Workspace {
  cursor?: string;
  registryConfigured?: boolean;
  live?: boolean;
  sessionSeconds?: number;
  programs: import('./program.ts').Entry[];
  custom: boolean;
  savedProgramId?: number;
  me: User;
  people: Person[];
  cases: Matter[];
  users: User[];
  rules: Rule[];
  policy: Record<keyof typeof types, number>;
  llm?: Settings;
  license: License;
  demo?: boolean;
  signed?: boolean;
  createdCaseId?: number;
  savedPersonId?: number;
}
export const open = (m: Matter) => ['checking', 'waiting', 'new'].includes(m.status);
export const matches = (p: Person, q: string) =>
  [p.name, p.shortName, p.phone, p.email, p.inn, p.ogrn]
    .join(' ')
    .toLowerCase()
    .includes(q.trim().toLowerCase());
