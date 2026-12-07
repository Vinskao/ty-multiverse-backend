DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'people' AND column_name = 'known_as'
    ) THEN
        UPDATE public.people
        SET title = known_as, version = COALESCE(version, 0) + 1
        WHERE NULLIF(btrim(title), '') IS NULL AND NULLIF(btrim(known_as), '') IS NOT NULL;
    END IF;
END $$;
