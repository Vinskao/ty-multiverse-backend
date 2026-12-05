package tw.com.tymbackend.module.people.dao;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;

/** people_relationship 資料表（見 db/people_relationship.sql）。 */
@Repository
public class PeopleRelationshipStore {

    private static final String UPSERT = """
            insert into people_relationship(person, other, kind, label, label_en, lust, love, friendship) values (?,?,?,?,?,?,?,?)
            on conflict (person, other) do update set kind = excluded.kind, label = excluded.label,
              label_en = excluded.label_en, lust = excluded.lust, love = excluded.love,
              friendship = excluded.friendship, updated_at = now()
            """;

    private final JdbcTemplate db;

    public PeopleRelationshipStore(JdbcTemplate db) {
        this.db = db;
    }

    /** 這個人寫過的、以及別人寫到他的所有列。 */
    public List<PeopleRelationship> involving(String name) {
        return db.query("""
                select person, other, kind, label, label_en, lust, love, friendship
                from people_relationship where person = ? or other = ?
                """,
                (row, n) -> new PeopleRelationship(row.getString("person"), row.getString("other"),
                        row.getString("kind"), row.getString("label"), row.getString("label_en"),
                        row.getInt("lust"), row.getInt("love"), row.getInt("friendship")),
                name, name);
    }

    public void upsert(PeopleRelationship r) {
        db.update(UPSERT, args(r));
    }

    /**
     * 整批寫入（同一個交易，失敗就全部不寫）。{@code prune} 為 true 時，資料表裡不在這批裡的列會被刪除，
     * 讓試算表成為唯一來源。
     */
    @Transactional
    public void replaceBatch(List<PeopleRelationship> rows, boolean prune) {
        db.batchUpdate(UPSERT, rows.stream().map(PeopleRelationshipStore::args).toList());
        if (!prune) {
            return;
        }
        Set<String> keep = new HashSet<>();
        rows.forEach(r -> keep.add(r.getPerson() + "\u0000" + r.getOther()));
        List<Object[]> stale = db.query("select person, other from people_relationship",
                (row, n) -> new Object[] { row.getString(1), row.getString(2) }).stream()
                .filter(k -> !keep.contains(k[0] + "\u0000" + k[1])).toList();
        if (!stale.isEmpty()) {
            db.batchUpdate("delete from people_relationship where person = ? and other = ?", stale);
        }
    }

    /** @return 刪掉幾列 */
    public int delete(String person, String other) {
        return db.update("delete from people_relationship where person = ? and other = ?", person, other);
    }

    private static Object[] args(PeopleRelationship r) {
        return new Object[] { r.getPerson(), r.getOther(), r.getKind(), r.getLabel(), r.getLabelEn(),
                r.getLust(), r.getLove(), r.getFriendship() };
    }
}
