-- memberMain dropped age and gaveBirth (2026-12-08). Apply only after backend, consumer, gateway and Maya
-- no longer use these columns, and after backing up. Destructive.
ALTER TABLE people DROP COLUMN IF EXISTS age, DROP COLUMN IF EXISTS gave_birth;
