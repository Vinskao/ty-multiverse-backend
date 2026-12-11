-- Apply before deploying services that read or write people.trait.
SET LOCAL lock_timeout = '5s';

ALTER TABLE people ADD COLUMN IF NOT EXISTS trait VARCHAR(11)
    CONSTRAINT people_trait_allowed CHECK (trait IN ('dominant', 'submissive'));
