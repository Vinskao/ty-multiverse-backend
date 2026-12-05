package tw.com.tymbackend.module.people.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.dto.RelationshipView;
import tw.com.tymbackend.module.people.domain.vo.People;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;

/**
 * 把「手動填的關係」與「由部門／軍團／陣營推導的關係」合併成某個人眼中的完整名單。
 *
 * <p>規則（優先序）：自己填的 → 只有對方填過的 → 同部門 → 同軍團 → 同陣營 → 尚無往來。
 * 純函式、不碰資料庫，所以可以不啟動 Spring 就測。</p>
 */
public final class RelationshipResolver {

    public static final String SOURCE_MANUAL = "manual";
    public static final String SOURCE_MANUAL_REVERSE = "manual-reverse";
    public static final String SOURCE_DERIVED = "derived";
    public static final String SOURCE_NONE = "none";

    /** 四項分數的上限；下限一律 0（與遊戲的 stat 夾在 0..STAT_MAX 相同）。 */
    public static final int MAX_VALUE = 100;

    private RelationshipResolver() {
    }

    public static List<RelationshipView> resolve(People self, List<People> all, List<PeopleRelationship> stored,
            Map<String, RelationshipScores> scores) {
        Map<String, PeopleRelationship> own = new HashMap<>();
        Map<String, PeopleRelationship> reverse = new HashMap<>();
        for (PeopleRelationship row : stored) {
            if (Objects.equals(row.getPerson(), self.getName())) {
                own.put(row.getOther(), row);
            } else if (Objects.equals(row.getOther(), self.getName())) {
                reverse.put(row.getPerson(), row);
            }
        }

        List<Ranked> ranked = new ArrayList<>();
        for (People other : all) {
            if (Objects.equals(other.getName(), self.getName())) {
                continue;
            }
            PeopleRelationship mine = own.get(other.getName());
            PeopleRelationship theirs = reverse.get(other.getName());
            RelationshipScores value = scores.getOrDefault(other.getName(), RelationshipScores.ZERO);
            if (mine != null) {
                ranked.add(manual(other, mine, SOURCE_MANUAL, value));
            } else if (theirs != null) {
                ranked.add(manual(other, theirs, SOURCE_MANUAL_REVERSE, value));
            } else {
                ranked.add(derived(self, other, value));
            }
        }

        return ranked.stream()
                .sorted(Comparator.<Ranked>comparingInt(r -> -total(r.view))
                        .thenComparingInt(r -> r.tier)
                        .thenComparing(r -> r.view.name()))
                .map(r -> r.view)
                .toList();
    }

    private static Ranked manual(People other, PeopleRelationship row, String source, RelationshipScores value) {
        return ranked(0, other, row.getKind(), row.getLabel(), row.getLabelEn(), source, value);
    }

    private static Ranked derived(People self, People other, RelationshipScores value) {
        if (sameId(self.getDeptId(), other.getDeptId())) {
            return ranked(1, other, "same-dept", "同部門", "Same department", SOURCE_DERIVED, value);
        }
        if (sameId(self.getArmyId(), other.getArmyId())) {
            return ranked(2, other, "same-army", "同軍團", "Same army", SOURCE_DERIVED, value);
        }
        if (sameText(self.getFaction(), other.getFaction())) {
            return ranked(3, other, "same-faction", "同陣營", "Same faction", SOURCE_DERIVED, value);
        }
        return ranked(4, other, "none", "尚無往來", "No known ties", SOURCE_NONE, value);
    }

    private static Ranked ranked(int tier, People other, String kind, String label, String labelEn,
            String source, RelationshipScores score) {
        return new Ranked(tier, new RelationshipView(other.getName(), other.getCodeName(), kind, label, labelEn,
                clamp(score.lust()), clamp(score.love()), clamp(score.friendship()), clamp(score.hatred()), source));
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(MAX_VALUE, v));
    }

    private static int total(RelationshipView v) {
        return v.lust() + v.love() + v.friendship() + v.hatred();
    }

    private static boolean sameId(Integer a, Integer b) {
        return a != null && a.equals(b);
    }

    private static boolean sameText(String a, String b) {
        return a != null && !a.isBlank() && a.trim().equalsIgnoreCase(b == null ? "" : b.trim());
    }

    private record Ranked(int tier, RelationshipView view) {
    }
}
