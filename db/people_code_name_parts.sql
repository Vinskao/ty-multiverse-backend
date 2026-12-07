-- 2026-12-07: codeName 拆成名／姓，稱號獨立一欄。可重複執行。
ALTER TABLE people ADD COLUMN IF NOT EXISTS code_first_name VARCHAR(255);
ALTER TABLE people ADD COLUMN IF NOT EXISTS code_last_name VARCHAR(255);
ALTER TABLE people ADD COLUMN IF NOT EXISTS title VARCHAR(255);

-- 資料同步到新欄位並確認後，移除舊欄（2026-12-07 已在正式庫執行）。
ALTER TABLE people DROP COLUMN IF EXISTS name_original, DROP COLUMN IF EXISTS code_name;
