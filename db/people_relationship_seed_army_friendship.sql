-- Manual data migration. Run with psql -1 -v ON_ERROR_STOP=1 -f.
CREATE TABLE IF NOT EXISTS people_relationship_seed_run (
    seed_name text PRIMARY KEY,
    applied_at timestamptz NOT NULL DEFAULT now()
);

WITH claimed AS (
    INSERT INTO people_relationship_seed_run (seed_name)
    VALUES ('2026-12-06-army-friendship-50')
    ON CONFLICT (seed_name) DO NOTHING
    RETURNING seed_name
), seeded AS (
    INSERT INTO people_relationship_score (person, other, friendship)
    SELECT a.name, b.name, 50
    FROM claimed
    CROSS JOIN people a
    JOIN people b ON b.army_id = a.army_id
        AND b.name <> a.name
        AND lower(btrim(b.army_name)) = lower(btrim(a.army_name))
        AND lower(btrim(b.faction)) = lower(btrim(a.faction))
    WHERE nullif(btrim(a.army_name), '') IS NOT NULL
      AND nullif(btrim(a.faction), '') IS NOT NULL
    ON CONFLICT (person, other) DO NOTHING
    RETURNING person
)
SELECT EXISTS (SELECT FROM claimed) AS claimed, count(*) AS initialized_directions FROM seeded;
