-- Runs of signed-in members (docs/MY_RUNS.md). The backend creates this table at start; apply by hand only if its account may not.
-- subject is the Keycloak user id. The route is trimmed by RunRoute before it is stored; no start time is kept (source_id is a hash).
CREATE TABLE IF NOT EXISTS member_run (
    id uuid PRIMARY KEY,
    subject varchar(64) NOT NULL,
    source_id varchar(64) NOT NULL,
    activity varchar(40) NOT NULL,
    day date NOT NULL,
    distance_m double precision NOT NULL,
    duration_s double precision NOT NULL,
    ascent_m double precision,
    route text,
    shared boolean DEFAULT false NOT NULL,
    UNIQUE (subject, source_id)
);
-- 2026-12-24: the member's own figures; a workout without a map keeps no route.
ALTER TABLE member_run ALTER COLUMN route DROP NOT NULL;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS moving_s double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS moving_m double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS best_1k_s double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS best_5k_s double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS avg_hr double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS max_hr double precision;
ALTER TABLE member_run ADD COLUMN IF NOT EXISTS profile text;
-- 2026-12-24: one upload key per member for the iPhone shortcut; only the SHA-256 of the key is kept.
CREATE TABLE IF NOT EXISTS member_phone_key (
    subject varchar(64) PRIMARY KEY,
    key_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamp DEFAULT current_timestamp NOT NULL
);
