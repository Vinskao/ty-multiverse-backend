package tw.com.tymbackend.module.people.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.dto.RelationshipView;
import tw.com.tymbackend.module.people.domain.vo.People;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;

class RelationshipResolverTest {

    private static People person(String name, Integer armyId, Integer deptId, String faction) {
        People p = new People();
        p.setName(name);
        p.setCodeFirstName(name + " Code");
        p.setArmyId(armyId);
        p.setArmyName(armyId == null ? null : "army" + armyId);
        p.setDeptId(deptId);
        p.setDeptName(deptId == null ? null : "dept" + deptId);
        p.setFaction(faction);
        return p;
    }

    private static PeopleRelationship stored(String from, String to, String kind, String label,
            int lust, int love, int friendship) {
        PeopleRelationship r = new PeopleRelationship();
        r.setPerson(from);
        r.setOther(to);
        r.setKind(kind);
        r.setLabel(label);
        r.setLust(lust);
        r.setLove(love);
        r.setFriendship(friendship);
        return r;
    }

    private static RelationshipView find(List<RelationshipView> views, String name) {
        return views.stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void resolve_Should_ListEveryOtherPersonAndNeverSelf_When_NoStoredRelationships() {
        People self = person("Wavo", 1, 1, "Lily Palais");
        List<People> all = List.of(self, person("Chiaki", 2, 2, "Lily Palais"), person("Sayuri", 3, 3, null));

        List<RelationshipView> views = RelationshipResolver.resolve(self, all, List.of(), Map.of());

        assertEquals(2, views.size());
        assertFalse(views.stream().anyMatch(v -> v.name().equals("Wavo")));
    }

    @Test
    void resolve_Should_PreferStoredLabel_When_ManualRelationshipExists() {
        People self = person("Chiaki", 2, 2, "Lily Palais");
        People other = person("Sayuri", 2, 2, "Lily Palais");
        PeopleRelationship manual = stored("Chiaki", "Sayuri", "rival", "嘴上不饒人，其實最在意", 10, 20, 30);

        RelationshipView view = find(
                RelationshipResolver.resolve(self, List.of(self, other), List.of(manual),
                        Map.of("Sayuri", new RelationshipScores(20, 10, 30, 5))), "Sayuri");

        assertEquals("rival", view.kind());
        assertEquals("嘴上不饒人，其實最在意", view.label());
        assertEquals(10, view.lust());
        assertEquals(20, view.love());
        assertEquals(30, view.friendship());
        assertEquals(5, view.hatred());
        assertEquals("manual", view.source());
    }

    @Test
    void resolve_Should_FallBackToOthersViewpoint_When_OnlyReverseRelationshipStored() {
        People self = person("Sayuri", 1, 1, null);
        People other = person("Chiaki", 2, 2, null);
        PeopleRelationship reverse = stored("Chiaki", "Sayuri", "friend", "最好的朋友", 0, 0, 80);

        RelationshipView view = find(
                RelationshipResolver.resolve(self, List.of(self, other), List.of(reverse), Map.of()), "Chiaki");

        assertEquals("friend", view.kind());
        assertEquals("manual-reverse", view.source());
        assertEquals(0, view.friendship());
    }

    @Test
    void resolve_Should_PreferOwnViewpoint_When_BothDirectionsStored() {
        People self = person("Sayuri", 1, 1, null);
        People other = person("Chiaki", 2, 2, null);
        List<PeopleRelationship> both = List.of(
                stored("Chiaki", "Sayuri", "friend", "她眼中的朋友", 0, 0, 80),
                stored("Sayuri", "Chiaki", "rival", "我眼中的對手", 0, 0, 0));

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), both, Map.of()), "Chiaki");

        assertEquals("rival", view.kind());
        assertEquals("manual", view.source());
    }

    @Test
    void resolve_Should_DeriveSameDepartment_When_DeptIdMatches() {
        People self = person("Wavo", 1, 7, null);
        People other = person("Xica", 9, 7, null);

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(), Map.of()), "Xica");

        assertEquals("same-dept", view.kind());
        assertEquals("derived", view.source());
        assertEquals("同部門", view.label());
    }

    @Test
    void resolve_Should_DeriveSameArmy_When_OnlyArmyMatches() {
        People self = person("Wavo", 1, 1, null);
        People other = person("Xica", 1, 2, null);

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(), Map.of()), "Xica");

        assertEquals("same-army", view.kind());
    }

    @Test
    void resolve_Should_DeriveSameFaction_When_OnlyFactionMatches() {
        People self = person("Wavo", 1, 1, "Lily Palais");
        People other = person("Xica", 2, 2, "Lily Palais");

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(), Map.of()), "Xica");

        assertEquals("same-faction", view.kind());
    }

    @Test
    void resolve_Should_NotTreatMissingIdsAsEqual_When_BothHaveNullDeptAndArmy() {
        People self = person("Wavo", null, null, null);
        People other = person("Xica", null, null, null);

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(), Map.of()), "Xica");

        assertEquals("none", view.kind());
    }

    @Test
    void resolve_Should_NotTreatBlankFactionsAsEqual_When_BothBlank() {
        People self = person("Wavo", null, null, " ");
        People other = person("Xica", null, null, " ");

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(), Map.of()), "Xica");

        assertEquals("none", view.kind());
    }

    @Test
    void resolve_Should_SortByScoresThenByRelationshipTier() {
        People self = person("Wavo", 1, 1, "Lily Palais");
        People stranger = person("Stranger", 8, 8, "Other");
        People faction = person("Faction", 2, 2, "Lily Palais");
        People army = person("Army", 1, 2, null);
        People dept = person("Dept", 3, 1, null);
        People manual = person("Manual", 5, 5, null);
        PeopleRelationship m = stored("Wavo", "Manual", "lover", "戀人", 0, 90, 0);

        List<String> order = RelationshipResolver
                .resolve(self, List.of(self, stranger, faction, army, dept, manual), List.of(m),
                        Map.of("Stranger", new RelationshipScores(0, 0, 0, 95))).stream()
                .map(RelationshipView::name).toList();

        assertEquals(List.of("Stranger", "Manual", "Dept", "Army", "Faction"), order);
    }

    @Test
    void resolve_Should_SortManualByTotalOfThreeValues_When_SeveralManual() {
        People self = person("Wavo", null, null, null);
        People a = person("Mild", null, null, null);
        People b = person("Pal", null, null, null);
        People c = person("Lover", null, null, null);
        People d = person("Zero", null, null, null);
        List<PeopleRelationship> rows = List.of(
                stored("Wavo", "Mild", "friend", "普通朋友", 0, 0, 10),
                stored("Wavo", "Pal", "friend", "老朋友", 0, 0, 60),
                stored("Wavo", "Zero", "acquaintance", "點頭之交", 0, 0, 0),
                stored("Wavo", "Lover", "lover", "戀人", 20, 90, 0));

        List<String> order = RelationshipResolver.resolve(self, List.of(self, a, b, c, d), rows, Map.of(
                "Mild", new RelationshipScores(0, 0, 10, 0), "Pal", new RelationshipScores(0, 0, 60, 0),
                "Lover", new RelationshipScores(90, 20, 0, 0))).stream()
                .map(RelationshipView::name).toList();

        assertEquals(List.of("Lover", "Pal", "Mild", "Zero"), order);
    }

    @Test
    void resolve_Should_ReportZeroForAllFourValues_When_RelationshipIsDerivedOrNone() {
        People self = person("Wavo", 1, 1, null);
        People mate = person("Mate", 9, 1, null);
        People stranger = person("Stranger", 8, 8, null);

        List<RelationshipView> views = RelationshipResolver.resolve(self, List.of(self, mate, stranger), List.of(), Map.of());

        for (RelationshipView v : views) {
            assertEquals(0, v.lust());
            assertEquals(0, v.love());
            assertEquals(0, v.friendship());
            assertEquals(0, v.hatred());
        }
    }

    @Test
    void resolve_Should_IgnoreStoredRowsPointingAtUnknownPeople_When_OtherWasDeleted() {
        People self = person("Wavo", null, null, null);
        PeopleRelationship ghost = stored("Wavo", "Ghost", "friend", "已不存在", 0, 0, 50);

        List<RelationshipView> views = RelationshipResolver.resolve(self, List.of(self), List.of(ghost), Map.of());

        assertTrue(views.isEmpty());
    }

    @Test
    void resolve_Should_ClampEachValueToZeroAndHundred_When_StoredValueIsOutOfBounds() {
        People self = person("Wavo", null, null, null);
        People other = person("Xica", null, null, null);
        PeopleRelationship wild = stored("Wavo", "Xica", "lover", "太愛了", -5, 500, 100);

        RelationshipView view = find(RelationshipResolver.resolve(self, List.of(self, other), List.of(wild),
                Map.of("Xica", new RelationshipScores(500, -5, 100, 300))), "Xica");

        assertEquals(0, view.lust());
        assertEquals(100, view.love());
        assertEquals(100, view.friendship());
        assertEquals(100, view.hatred());
    }
}
