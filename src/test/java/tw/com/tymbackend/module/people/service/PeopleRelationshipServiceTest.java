package tw.com.tymbackend.module.people.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tw.com.tymbackend.module.people.dao.PeopleRelationshipStore;
import tw.com.tymbackend.module.people.dao.PeopleRepository;
import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.vo.People;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;

@ExtendWith(MockitoExtension.class)
class PeopleRelationshipServiceTest {

    @Mock PeopleRepository people;
    @Mock PeopleRelationshipStore store;
    @InjectMocks PeopleRelationshipService service;

    private static People p(String name) {
        People x = new People();
        x.setName(name);
        return x;
    }

    private static PeopleRelationship rel(String a, String b) {
        return new PeopleRelationship(a, b, "friend", "好友", null, 0, 0, 50);
    }

    @Test
    void increment_OnlyWritesValidatedDirectedScores() {
        var delta = new RelationshipScores(10, 0, 0, 5);
        var result = new RelationshipScores(100, 0, 0, 20);
        when(people.existsByName("A")).thenReturn(true);
        when(people.existsByName("B")).thenReturn(true);
        when(store.increment("A", "B", delta)).thenReturn(result);

        assertEquals(result, service.increment(" A ", "B", delta));
        assertThrows(IllegalArgumentException.class, () -> service.increment("A", "A", delta));
        assertThrows(IllegalArgumentException.class, () -> service.increment("A", "B", RelationshipScores.ZERO));
        assertThrows(IllegalArgumentException.class, () -> service.increment("A", "B", new RelationshipScores(0, 0, 0, -1)));
        verify(store).increment("A", "B", delta);
    }

    @Test
    void relationshipsOf_Should_ReturnEmpty_When_PersonUnknown() {
        when(people.findByName("Ghost")).thenReturn(Optional.empty());
        assertTrue(service.relationshipsOf("Ghost").isEmpty());
    }

    @Test
    void relationshipsOf_Should_CombineStoredRowsWithEveryoneElse() {
        when(people.findByName("A")).thenReturn(Optional.of(p("A")));
        when(people.findAll()).thenReturn(List.of(p("A"), p("B"), p("C")));
        when(store.involving("A")).thenReturn(List.of(rel("A", "B")));

        var views = service.relationshipsOf("A").orElseThrow();

        assertEquals(2, views.size());
        assertEquals("B", views.get(0).name());
        assertEquals("manual", views.get(0).source());
    }

    @Test
    void upsert_Should_StoreTrimmedRow_When_Valid() {
        when(people.existsByName("A")).thenReturn(true);
        when(people.existsByName("B")).thenReturn(true);

        PeopleRelationship saved = service.upsert(new PeopleRelationship(" A ", "B", " friend ", " 好友 ", "  ", null, null, null));

        assertEquals("A", saved.getPerson());
        assertEquals("好友", saved.getLabel());
        assertNull(saved.getLabelEn());
        assertEquals(0, saved.getLust());
        assertEquals(0, saved.getLove());
        assertEquals(0, saved.getFriendship());
        verify(store).upsert(saved);
    }

    @Test
    void upsert_Should_Reject_When_SamePerson() {
        assertThrows(IllegalArgumentException.class, () -> service.upsert(rel("A", "A")));
        verify(store, never()).upsert(any());
    }

    @Test
    void upsert_Should_Reject_When_OnePersonDoesNotExist() {
        when(people.existsByName("A")).thenReturn(true);
        when(people.existsByName("Ghost")).thenReturn(false);
        assertThrows(IllegalArgumentException.class, () -> service.upsert(rel("A", "Ghost")));
        verify(store, never()).upsert(any());
    }

    @Test
    void upsert_Should_Reject_When_AnyValueOutOfRange() {
        for (int bad : new int[] { -1, 101 }) {
            PeopleRelationship lust = rel("A", "B");
            lust.setLust(bad);
            assertThrows(IllegalArgumentException.class, () -> service.upsert(lust));
            PeopleRelationship love = rel("A", "B");
            love.setLove(bad);
            assertThrows(IllegalArgumentException.class, () -> service.upsert(love));
            PeopleRelationship friendship = rel("A", "B");
            friendship.setFriendship(bad);
            assertThrows(IllegalArgumentException.class, () -> service.upsert(friendship));
        }
    }

    @Test
    void syncAll_Should_UpsertEveryRowInOneBatch_When_AllValid() {
        when(people.findAllNames()).thenReturn(List.of("A", "B", "C"));

        int n = service.syncAll(List.of(rel("A", "B"), rel("B", "A"), rel("A", "C")), false);

        assertEquals(3, n);
        verify(store).replaceBatch(any(), org.mockito.ArgumentMatchers.eq(false));
    }

    @Test
    void syncAll_Should_WriteNothingAndNameTheBadRows_When_AnyRowInvalid() {
        when(people.findAllNames()).thenReturn(List.of("A", "B"));
        PeopleRelationship ghost = rel("A", "Ghost");
        PeopleRelationship self = rel("B", "B");

        RelationshipSyncException e = assertThrows(RelationshipSyncException.class,
                () -> service.syncAll(List.of(rel("A", "B"), ghost, self), true));

        assertEquals(2, e.problems().size());
        assertTrue(e.problems().get(0).contains("row 2"));
        assertTrue(e.problems().get(1).contains("row 3"));
        verify(store, never()).replaceBatch(any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void syncAll_Should_RefuseToPruneWithAnEmptyList() {
        assertThrows(IllegalArgumentException.class, () -> service.syncAll(List.of(), true));
        verify(store, never()).replaceBatch(any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void syncAll_Should_RejectDuplicatePairs() {
        when(people.findAllNames()).thenReturn(List.of("A", "B"));
        assertThrows(RelationshipSyncException.class,
                () -> service.syncAll(List.of(rel("A", "B"), rel("A", "B")), false));
        verify(store, never()).replaceBatch(any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void upsert_Should_Reject_When_KindOrLabelInvalid() {
        PeopleRelationship badKind = rel("A", "B");
        badKind.setKind("Not Valid");
        assertThrows(IllegalArgumentException.class, () -> service.upsert(badKind));
        PeopleRelationship blankLabel = rel("A", "B");
        blankLabel.setLabel("  ");
        assertThrows(IllegalArgumentException.class, () -> service.upsert(blankLabel));
        PeopleRelationship longLabel = rel("A", "B");
        longLabel.setLabel("x".repeat(81));
        assertThrows(IllegalArgumentException.class, () -> service.upsert(longLabel));
    }

    @Test
    void upsert_Should_Reject_When_NullBody() {
        assertThrows(IllegalArgumentException.class, () -> service.upsert(null));
    }

    @Test
    void delete_Should_ReportWhetherARowWasRemoved() {
        when(store.delete("A", "B")).thenReturn(1);
        when(store.delete("A", "C")).thenReturn(0);
        assertTrue(service.delete("A", "B"));
        assertFalse(service.delete("A", "C"));
    }
}
