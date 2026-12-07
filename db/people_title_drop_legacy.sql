-- Run after the backend and Rust consumer releases no longer query this column.
ALTER TABLE public.people DROP COLUMN IF EXISTS known_as;
