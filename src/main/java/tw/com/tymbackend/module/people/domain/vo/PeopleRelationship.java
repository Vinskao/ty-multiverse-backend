package tw.com.tymbackend.module.people.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 「person 眼中的 other」：有方向的人物關係，一對人最多兩列（A→B、B→A）。
 *
 * <p>刻意不是 JPA entity：資料表由 {@code db/people_relationship.sql} 建立，和 health、palais 一樣走
 * JdbcTemplate，避免 Hibernate 的 {@code hbm2ddl=update} 自己改正式資料庫。沒有列的組合由
 * {@link tw.com.tymbackend.module.people.service.RelationshipResolver} 用部門／軍團／陣營推導。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PeopleRelationship {

    /** 誰的視角（people.name） */
    private String person;

    /** 對象（people.name） */
    private String other;

    /** friend / rival / enemy / lover / family / mentor / subordinate / complicated … */
    private String kind;

    /** 一句話描述（中文） */
    private String label;

    /** 一句話描述（英文，可為 null） */
    private String labelEn;

    /** 慾望 0 ~ 100，基礎 0。之後由兩人以上的集體事件拉高（尚未實作）。 */
    private Integer lust = 0;

    /** 愛 0 ~ 100，基礎 0 */
    private Integer love = 0;

    /** 友誼 0 ~ 100，基礎 0 */
    private Integer friendship = 0;
}
