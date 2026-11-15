DROP DATABASE IF EXISTS lawfirm_db;
CREATE DATABASE lawfirm_db;
\c lawfirm_db

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE roles (
  id SERIAL PRIMARY KEY,
  code VARCHAR(32) NOT NULL UNIQUE,
  name VARCHAR(128) NOT NULL,
  description TEXT
);

CREATE TABLE users (
  id SERIAL PRIMARY KEY,
  email VARCHAR(255) NOT NULL UNIQUE,
  password_hash BYTEA NOT NULL,
  full_name VARCHAR(255) NOT NULL,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE user_roles (
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  role_id INTEGER NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
  PRIMARY KEY (user_id, role_id)
);

CREATE INDEX idx_user_roles_user ON user_roles (user_id);
CREATE INDEX idx_user_roles_role ON user_roles (role_id);

CREATE TABLE persons (
  id SERIAL PRIMARY KEY,
  phone VARCHAR(64),
  email VARCHAR(255),
  address TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_persons_phone ON persons (phone) WHERE phone IS NOT NULL;
CREATE INDEX idx_persons_email ON persons (email) WHERE email IS NOT NULL;

CREATE TABLE individuals (
  person_id INTEGER PRIMARY KEY REFERENCES persons(id) ON DELETE CASCADE,
  full_name VARCHAR(512) NOT NULL,
  birth_date DATE
);

CREATE INDEX idx_individuals_name ON individuals (full_name);

CREATE TABLE legal_entities (
  person_id INTEGER PRIMARY KEY REFERENCES persons(id) ON DELETE CASCADE,
  name VARCHAR(512) NOT NULL,
  short_name VARCHAR(255),
  inn VARCHAR(32),
  ogrn VARCHAR(32)
);

CREATE INDEX idx_legal_entities_inn ON legal_entities (inn) WHERE inn IS NOT NULL;
CREATE INDEX idx_legal_entities_name ON legal_entities (name);

CREATE TABLE clients (
  id SERIAL PRIMARY KEY,
  person_id INTEGER NOT NULL UNIQUE REFERENCES persons(id) ON DELETE RESTRICT,
  merged_into_id INTEGER REFERENCES clients(id) ON DELETE SET NULL,
  created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_clients_person ON clients (person_id);
CREATE INDEX idx_clients_merged ON clients (merged_into_id) WHERE merged_into_id IS NOT NULL;
CREATE INDEX idx_clients_created_by ON clients (created_by);
CREATE INDEX idx_clients_updated_by ON clients (updated_by);

CREATE TABLE agents (
  id SERIAL PRIMARY KEY,
  person_id INTEGER NOT NULL UNIQUE REFERENCES persons(id) ON DELETE RESTRICT,
  commission_default NUMERIC(6,2) NOT NULL DEFAULT 0,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_agents_person ON agents (person_id);
CREATE INDEX idx_agents_created_by ON agents (created_by);

CREATE TABLE opponents (
  id SERIAL PRIMARY KEY,
  person_id INTEGER NOT NULL UNIQUE REFERENCES persons(id) ON DELETE RESTRICT,
  created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_opponents_person ON opponents (person_id);
CREATE INDEX idx_opponents_created_by ON opponents (created_by);

CREATE TABLE leads (
  id SERIAL PRIMARY KEY,
  client_id INTEGER NOT NULL REFERENCES clients(id) ON DELETE RESTRICT,
  opponent_id INTEGER NOT NULL REFERENCES opponents(id) ON DELETE RESTRICT,
  agent_id INTEGER NOT NULL REFERENCES agents(id) ON DELETE RESTRICT,
  description TEXT,
  commission NUMERIC(14,2),
  status VARCHAR(32) NOT NULL DEFAULT 'new' CHECK (status IN ('new', 'checking', 'active', 'closed', 'cancelled')),
  contract_signed_at TIMESTAMPTZ,
  created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_leads_client ON leads (client_id);
CREATE INDEX idx_leads_opponent ON leads (opponent_id);
CREATE INDEX idx_leads_agent ON leads (agent_id);
CREATE INDEX idx_leads_status ON leads (status);
CREATE INDEX idx_leads_created ON leads (created_at DESC);
CREATE INDEX idx_leads_created_by ON leads (created_by);
CREATE INDEX idx_leads_updated_by ON leads (updated_by);

CREATE TABLE conflict_checks (
  id SERIAL PRIMARY KEY,
  lead_id INTEGER NOT NULL REFERENCES leads(id) ON DELETE CASCADE,
  opponent_id INTEGER NOT NULL REFERENCES opponents(id) ON DELETE RESTRICT,
  result VARCHAR(16) NOT NULL CHECK (result IN ('ok', 'warning', 'blocked')),
  reason TEXT,
  checked_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  checked_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_conflicts_lead ON conflict_checks (lead_id);
CREATE INDEX idx_conflicts_opponent ON conflict_checks (opponent_id);
CREATE INDEX idx_conflicts_checked_by ON conflict_checks (checked_by);

CREATE TABLE business_rules (
  id SERIAL PRIMARY KEY,
  rule_type VARCHAR(64) NOT NULL,
  name VARCHAR(255) NOT NULL,
  definition JSONB NOT NULL,
  is_active BOOLEAN NOT NULL DEFAULT TRUE,
  created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_rules_type ON business_rules (rule_type);
CREATE INDEX idx_rules_active ON business_rules (is_active) WHERE is_active = TRUE;
CREATE INDEX idx_rules_def ON business_rules USING GIN (definition);
CREATE INDEX idx_rules_created_by ON business_rules (created_by);
CREATE INDEX idx_rules_updated_by ON business_rules (updated_by);

CREATE TABLE llm_settings (
  id SERIAL PRIMARY KEY,
  provider VARCHAR(64) NOT NULL,
  base_url VARCHAR(512) NOT NULL,
  model VARCHAR(128) NOT NULL,
  api_token_encrypted BYTEA NOT NULL,
  is_active BOOLEAN NOT NULL DEFAULT FALSE,
  updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_llm_updated_by ON llm_settings (updated_by);

CREATE TABLE license_activations (
  id BIGSERIAL PRIMARY KEY,
  activation_key VARCHAR(32) NOT NULL UNIQUE,
  jwt_token TEXT,
  last_successful_sync TIMESTAMPTZ
);

CREATE INDEX idx_license_key ON license_activations (activation_key);