package tw.com.tymbackend.module.people.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.stereotype.Service;

import tw.com.tymbackend.module.people.dao.PeopleRelationshipStore;
import tw.com.tymbackend.module.people.dao.PeopleRepository;
import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.dto.RelationshipView;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;

@Service
public class PeopleRelationshipService {

    private final PeopleRepository people;
    private final PeopleRelationshipStore store;

    public PeopleRelationshipService(PeopleRepository people, PeopleRelationshipStore store) {
        this.people = people;
        this.store = store;
    }

    /** 這個人眼中所有其他人；找不到這個人時回 empty。 */
    public Optional<List<RelationshipView>> relationshipsOf(String name) {
        return people.findByName(name)
                .map(self -> RelationshipResolver.resolve(self, people.findAll(), store.involving(name),
                        store.scoresFrom(name)));
    }

    public RelationshipScores increment(String person, String other, RelationshipScores delta) {
        if (blank(person) || blank(other) || person.trim().equals(other.trim())) {
            throw new IllegalArgumentException("person and other must identify two different people");
        }
        String from = person.trim();
        String to = other.trim();
        value("love", delta.love());
        value("lust", delta.lust());
        value("friendship", delta.friendship());
        value("hatred", delta.hatred());
        if (delta.equals(RelationshipScores.ZERO)) {
            throw new IllegalArgumentException("at least one score increment must be positive");
        }
        if (!people.existsByName(from) || !people.existsByName(to)) {
            throw new IllegalArgumentException("unknown person or other");
        }
        return store.increment(from, to, delta);
    }

    /** @throws IllegalArgumentException 欄位不合法，或其中一人不存在 */
    public PeopleRelationship upsert(PeopleRelationship in) {
        PeopleRelationship clean = validate(in, people::existsByName);
        store.upsert(clean);
        return clean;
    }

    /**
     * 試算表整批同步。先驗證每一列，有任何錯就整批不寫並丟 {@link RelationshipSyncException}。
     *
     * @param prune true 時刪掉資料表裡不在這批的列；空清單搭配 prune 一律拒絕，避免誤清空
     * @return 寫入幾列
     */
    public int syncAll(List<PeopleRelationship> rows, boolean prune) {
        if (rows == null || rows.isEmpty()) {
            if (prune) {
                throw new IllegalArgumentException("refusing to prune with an empty list");
            }
            return 0;
        }
        Set<String> known = new HashSet<>(people.findAllNames());
        List<String> problems = new ArrayList<>();
        List<PeopleRelationship> clean = new ArrayList<>();
        Set<String> pairs = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            try {
                PeopleRelationship c = validate(rows.get(i), known::contains);
                if (!pairs.add(c.getPerson() + "\u0000" + c.getOther())) {
                    throw new IllegalArgumentException("duplicate pair " + c.getPerson() + " -> " + c.getOther());
                }
                clean.add(c);
            } catch (IllegalArgumentException e) {
                problems.add("row " + (i + 1) + ": " + e.getMessage());
            }
        }
        if (!problems.isEmpty()) {
            throw new RelationshipSyncException(problems);
        }
        store.replaceBatch(clean, prune);
        return clean.size();
    }

    /** @return 有刪到才是 true */
    public boolean delete(String person, String other) {
        return store.delete(person, other) > 0;
    }

    private static PeopleRelationship validate(PeopleRelationship in, Predicate<String> exists) {
        if (in == null || blank(in.getPerson()) || blank(in.getOther())) {
            throw new IllegalArgumentException("person and other are required");
        }
        String person = in.getPerson().trim();
        String other = in.getOther().trim();
        if (person.equals(other)) {
            throw new IllegalArgumentException("a person cannot have a relationship with themself");
        }
        if (blank(in.getKind()) || !in.getKind().trim().matches("[a-z][a-z-]{0,30}")) {
            throw new IllegalArgumentException("kind must be lowercase letters and dashes");
        }
        if (blank(in.getLabel()) || in.getLabel().trim().length() > 80) {
            throw new IllegalArgumentException("label must be 1-80 characters");
        }
        if (in.getLabelEn() != null && in.getLabelEn().trim().length() > 80) {
            throw new IllegalArgumentException("labelEn must be at most 80 characters");
        }
        int lust = value("lust", in.getLust());
        int love = value("love", in.getLove());
        int friendship = value("friendship", in.getFriendship());
        if (!exists.test(person)) {
            throw new IllegalArgumentException("unknown person " + person);
        }
        if (!exists.test(other)) {
            throw new IllegalArgumentException("unknown person " + other);
        }
        String labelEn = blank(in.getLabelEn()) ? null : in.getLabelEn().trim();
        return new PeopleRelationship(person, other, in.getKind().trim(), in.getLabel().trim(), labelEn,
                lust, love, friendship);
    }

    private static int value(String field, Integer v) {
        int n = v == null ? 0 : v;
        if (n < 0 || n > RelationshipResolver.MAX_VALUE) {
            throw new IllegalArgumentException(field + " must be between 0 and " + RelationshipResolver.MAX_VALUE);
        }
        return n;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
