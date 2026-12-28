CREATE TABLE issuer (singleton INTEGER PRIMARY KEY CHECK(singleton=1), fingerprint TEXT NOT NULL);
CREATE TABLE licenses (
  id INTEGER PRIMARY KEY,
  name TEXT CHECK(length(trim(name)) BETWEEN 1 AND 160),
  digest TEXT NOT NULL UNIQUE,
  max_users INTEGER NOT NULL CHECK(max_users BETWEEN 1 AND 2147483647),
  expires INTEGER,
  revoked INTEGER NOT NULL DEFAULT 0 CHECK(revoked IN (0,1)),
  installation TEXT,
  key_id TEXT,
  last_seen INTEGER,
  CHECK ((installation IS NULL) = (key_id IS NULL))
);
CREATE TABLE history (
  license INTEGER NOT NULL REFERENCES licenses,
  installation TEXT NOT NULL,
  key_id TEXT NOT NULL,
  PRIMARY KEY (license, installation, key_id)
);
CREATE TABLE nonces (nonce TEXT PRIMARY KEY, valid_until INTEGER NOT NULL);
CREATE INDEX nonces_expiry ON nonces(valid_until);
CREATE TABLE events (
  id INTEGER PRIMARY KEY,
  name TEXT CHECK(length(trim(name)) BETWEEN 1 AND 160),
  at INTEGER NOT NULL,
  license INTEGER NOT NULL REFERENCES licenses,
  event TEXT NOT NULL,
  installation TEXT,
  max_users INTEGER NOT NULL,
  expires INTEGER
);
CREATE INDEX license_events ON events(license,id);
