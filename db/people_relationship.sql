-- 人物關係：有方向的「A 眼中的 B」。沒有列的組合由後端用部門／軍團／陣營推導，不必存。
-- 一列 = 這一對人的「起始定位」：一句話 + 三個值（慾望 lust、愛 love、友誼 friendship，0..100，基礎 0）。
-- 數值之後由兩人以上的集體事件拉高（尚未實作）。套用方式與驗證見 docs/PEOPLE_RELATIONSHIPS.md。可重複執行。
CREATE TABLE IF NOT EXISTS people_relationship (
    person     text NOT NULL REFERENCES people(name) ON UPDATE CASCADE ON DELETE CASCADE,
    other      text NOT NULL REFERENCES people(name) ON UPDATE CASCADE ON DELETE CASCADE,
    kind       text NOT NULL CHECK (kind ~ '^[a-z][a-z-]{0,30}$'),
    label      text NOT NULL CHECK (length(label) BETWEEN 1 AND 80),
    label_en   text CHECK (label_en IS NULL OR length(label_en) <= 80),
    lust       integer NOT NULL DEFAULT 0 CHECK (lust BETWEEN 0 AND 100),
    love       integer NOT NULL DEFAULT 0 CHECK (love BETWEEN 0 AND 100),
    friendship integer NOT NULL DEFAULT 0 CHECK (friendship BETWEEN 0 AND 100),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person, other),
    CHECK (person <> other)
);

-- 若先前用過只有 affinity 的舊版，補上新欄位並移除舊欄位（舊值是 -100..100 的單一好感度，無法對應三個值，直接丟棄）。
ALTER TABLE people_relationship ADD COLUMN IF NOT EXISTS lust       integer NOT NULL DEFAULT 0 CHECK (lust BETWEEN 0 AND 100);
ALTER TABLE people_relationship ADD COLUMN IF NOT EXISTS love       integer NOT NULL DEFAULT 0 CHECK (love BETWEEN 0 AND 100);
ALTER TABLE people_relationship ADD COLUMN IF NOT EXISTS friendship integer NOT NULL DEFAULT 0 CHECK (friendship BETWEEN 0 AND 100);
ALTER TABLE people_relationship DROP COLUMN IF EXISTS affinity;

-- 「別人寫到他」的查詢走反向索引；正向由主鍵涵蓋。
CREATE INDEX IF NOT EXISTS people_relationship_other ON people_relationship(other);
