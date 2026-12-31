-- Gargantua: one generic table of items, plus the devices allowed to sync.
CREATE TABLE IF NOT EXISTS items (
  id         TEXT PRIMARY KEY,
  kind       TEXT NOT NULL,
  parent     TEXT NOT NULL DEFAULT '',
  ord        INTEGER NOT NULL DEFAULT 0,
  title      TEXT NOT NULL DEFAULT '',
  body       TEXT NOT NULL DEFAULT '{}',   -- JSON
  updated_at INTEGER NOT NULL,             -- milliseconds since 1970
  deleted    INTEGER NOT NULL DEFAULT 0,
  seq        INTEGER NOT NULL DEFAULT 0    -- set by the triggers; never write it
);
CREATE INDEX IF NOT EXISTS items_seq ON items(seq);

CREATE TABLE IF NOT EXISTS counter (id INTEGER PRIMARY KEY CHECK (id = 1), n INTEGER NOT NULL);
INSERT OR IGNORE INTO counter (id, n) VALUES (1, 0);

-- Every write gets the next number, so rows written straight into D1 are pulled too.
CREATE TRIGGER IF NOT EXISTS items_added AFTER INSERT ON items BEGIN
  UPDATE counter SET n = n + 1 WHERE id = 1;
  UPDATE items SET seq = (SELECT n FROM counter WHERE id = 1) WHERE id = NEW.id;
END;
CREATE TRIGGER IF NOT EXISTS items_changed AFTER UPDATE OF kind, parent, ord, title, body, updated_at, deleted ON items BEGIN
  UPDATE counter SET n = n + 1 WHERE id = 1;
  UPDATE items SET seq = (SELECT n FROM counter WHERE id = 1) WHERE id = NEW.id;
END;

CREATE TABLE IF NOT EXISTS devices (
  token_hash TEXT PRIMARY KEY,             -- SHA-256 of the device token
  code       TEXT NOT NULL UNIQUE,         -- six-letter pairing code
  status     TEXT NOT NULL DEFAULT 'waiting',  -- waiting | approved | revoked
  created_at INTEGER NOT NULL,
  scope      TEXT NOT NULL DEFAULT 'all'        -- all | watch
);

-- When each parcel was last checked (5-minute limit).
CREATE TABLE IF NOT EXISTS checks (id TEXT PRIMARY KEY, at INTEGER NOT NULL);

