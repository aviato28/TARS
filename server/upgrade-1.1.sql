-- Gargantua 1.1: run once on an existing database. New installs get the same from schema.sql.
ALTER TABLE devices ADD COLUMN scope TEXT NOT NULL DEFAULT 'all';   -- all | watch

-- When each parcel was last checked, so the 5-minute limit survives without writing the item.
CREATE TABLE IF NOT EXISTS checks (id TEXT PRIMARY KEY, at INTEGER NOT NULL);
