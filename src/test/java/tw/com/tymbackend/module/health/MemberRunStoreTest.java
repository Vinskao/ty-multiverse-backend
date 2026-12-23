package tw.com.tymbackend.module.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class MemberRunStoreTest {
    private MemberRunStore store;
    private JdbcTemplate db;

    @BeforeEach
    void open() {
        db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY"));
        store = new MemberRunStore(db);
        store.createTable();
        store.createTable();   // every start asks again
    }

    private static HealthTcx.Parsed run(String key, double metres, double seconds) {
        return run(key, metres, seconds, 0);
    }

    private static HealthTcx.Parsed run(String key, double metres, double seconds, int daysEarlier) {
        var workout = new HealthDataStore.Workout(key, "Running", LocalDate.of(2026, 12, 19).minusDays(daysEarlier), metres, seconds, null);
        return new HealthTcx.Parsed(workout, new HealthTcx.Detail("Run", new TcxTrack().summarize()), List.of());
    }

    private static RunRoute route() {
        return new RunRoute(List.of(new RunRoute.Segment(List.of(0, 5), List.of(300, 310), List.of(25.0, 25.1), List.of(121.0, 121.1), java.util.Arrays.asList(5.0, null), List.of(150, 151))));
    }

    @Test
    void nobodySeesChangesOrDeletesAnotherMembersRun() {
        UUID id = store.save("alice", run("k1", 5000, 1500), route());
        assertThat(store.list("alice")).singleElement().satisfies(r -> assertThat(r).containsEntry("id", id.toString()).containsEntry("day", "2026-12-19")
                .containsEntry("km", 5.0).containsEntry("shared", false));
        assertThat(store.list("bob")).isEmpty();
        assertThat(store.own("bob", id)).isEmpty();
        assertThat(store.share("bob", id, true)).isFalse();
        assertThat(store.delete("bob", id)).isFalse();
        assertThat(store.deleteAll("bob")).isZero();
        assertThat(store.own("alice", id)).isPresent();
    }

    @Test
    void aRunIsPublicOnlyWhileItIsSharedAndThenWithoutHeartRate() {
        UUID id = store.save("alice", run("k1", 5000, 1500), route());
        assertThat(store.shared(id)).isEmpty();
        store.share("alice", id, true);
        assertThat(hr(store.shared(id).orElseThrow()).get(0).isNull()).isTrue();
        assertThat(hr(store.shared(id).orElseThrow())).hasSize(2);   // the page checks that all arrays are equally long
        assertThat(hr(store.own("alice", id).orElseThrow()).get(0).asInt()).isEqualTo(150);
        store.share("alice", id, false);
        assertThat(store.shared(id)).isEmpty();
    }

    @Test
    void theSameRunSentAgainKeepsItsIdAndItsSharing() {
        UUID id = store.save("alice", run("k1", 5000, 1500), route());
        store.share("alice", id, true);
        assertThat(store.save("alice", run("k1", 5000, 1500), route())).isEqualTo(id);
        assertThat(store.save("alice", run("other-second", 5050, 1510), route())).isEqualTo(id);
        assertThat(store.list("alice")).singleElement().satisfies(r -> assertThat(r).containsEntry("shared", true));
        assertThat(store.save("bob", run("k1", 5000, 1500), route())).isNotEqualTo(id);   // two people on the same run
    }

    @Test
    void aFullAccountStillTakesARunItAlreadyHas() {
        for (int i = 0; i < MemberRunStore.MAX_RUNS; i++) {
            store.save("alice", run("k" + i, 5000, 1500, i), route());
        }
        assertThat(store.list("alice")).hasSize(MemberRunStore.MAX_RUNS);
        assertThatThrownBy(() -> store.save("alice", run("new", 90_000, 90_000), route())).isInstanceOf(MemberRunStore.Full.class);
        store.save("alice", run("k0", 5000, 1500), route());
        assertThat(store.deleteAll("alice")).isEqualTo(MemberRunStore.MAX_RUNS);
    }

    @Test
    void theScriptForTheDatabaseMakesTheSameTable() throws Exception {
        String columns = "select column_name from information_schema.columns where table_name = 'member_run' order by ordinal_position";
        List<String> made = db.queryForList(columns, String.class);
        db.execute("drop table member_run");
        db.execute(java.nio.file.Files.readString(java.nio.file.Path.of("db/member_run.sql")).replaceAll("(?m)^--.*$", ""));
        assertThat(db.queryForList(columns, String.class)).isEqualTo(made).hasSize(10);
    }

    private static JsonNode hr(Map<String, Object> run) {
        return ((JsonNode) run.get("segments")).get(0).get("hr");
    }
}
