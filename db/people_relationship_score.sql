-- 分數與固定關係資料獨立，沒有紀錄時讀取四個 0。
CREATE TABLE IF NOT EXISTS people_relationship_score (
    person     text NOT NULL REFERENCES people(name) ON UPDATE CASCADE ON DELETE CASCADE,
    other      text NOT NULL REFERENCES people(name) ON UPDATE CASCADE ON DELETE CASCADE,
    love       integer NOT NULL DEFAULT 0 CHECK (love BETWEEN 0 AND 100),
    lust       integer NOT NULL DEFAULT 0 CHECK (lust BETWEEN 0 AND 100),
    friendship integer NOT NULL DEFAULT 0 CHECK (friendship BETWEEN 0 AND 100),
    hatred     integer NOT NULL DEFAULT 0 CHECK (hatred BETWEEN 0 AND 100),
    PRIMARY KEY (person, other),
    CHECK (person <> other)
);
CREATE INDEX IF NOT EXISTS people_relationship_score_other ON people_relationship_score(other);
