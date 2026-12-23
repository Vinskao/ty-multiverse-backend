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

    private static java.util.Optional<RunRoute> some() {
        return java.util.Optional.of(route());
    }

    private static RunRoute route() {
        return new RunRoute(List.of(new RunRoute.Segment(List.of(0, 5), List.of(300, 310), List.of(25.0, 25.1), List.of(121.0, 121.1), java.util.Arrays.asList(5.0, null), List.of(150, 151))));
    }

    @Test
    void nobodySeesChangesOrDeletesAnotherMembersRun() {
        UUID id = store.save("alice", run("k1", 5000, 1500), some());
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
    void aPhoneKeyOpensOnlyItsOwnersRecordsAndOnlyItsHashIsKept() {
        String first = store.newPhoneKey("alice");
        String bobs = store.newPhoneKey("bob");
        assertThat(first).startsWith("tym_").hasSizeGreaterThan(40).isNotEqualTo(bobs);
        assertThat(store.phoneKeyOwner(first)).contains("alice");
        assertThat(store.phoneKeyOwner(bobs)).contains("bob");
        assertThat(db.queryForList("select key_hash from member_phone_key", String.class)).hasSize(2).doesNotContain(first, bobs);
        String second = store.newPhoneKey("alice");   // a new one replaces the old one
        assertThat(store.phoneKeyOwner(first)).isEmpty();
        assertThat(store.phoneKeyOwner(second)).contains("alice");
        store.dropPhoneKey("alice");
        assertThat(store.phoneKeyOwner(second)).isEmpty();
        assertThat(store.hasPhoneKey("alice")).isFalse();
        assertThat(store.hasPhoneKey("bob")).isTrue();
        assertThat(store.phoneKeyOwner(null)).isEmpty();
        assertThat(store.phoneKeyOwner("")).isEmpty();
    }

    @Test
    void aRunIsPublicOnlyWhileItIsSharedAndThenWithoutHeartRate() {
        UUID id = store.save("alice", run("k1", 5000, 1500), some());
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
        UUID id = store.save("alice", run("k1", 5000, 1500), some());
        store.share("alice", id, true);
        assertThat(store.save("alice", run("k1", 5000, 1500), some())).isEqualTo(id);
        assertThat(store.save("alice", run("other-second", 5050, 1510), some())).isEqualTo(id);
        assertThat(store.list("alice")).singleElement().satisfies(r -> assertThat(r).containsEntry("shared", true));
        assertThat(store.save("bob", run("k1", 5000, 1500), some())).isNotEqualTo(id);   // two people on the same run
    }

    @Test
    void aFullAccountStillTakesARunItAlreadyHas() {
        for (int i = 0; i < MemberRunStore.MAX_RUNS; i++) {
            store.save("alice", run("k" + i, 5000, 1500, i), some());
        }
        assertThat(store.list("alice")).hasSize(MemberRunStore.MAX_RUNS);
        assertThatThrownBy(() -> store.save("alice", run("new", 90_000, 90_000), some())).isInstanceOf(MemberRunStore.Full.class);
        store.save("alice", run("k0", 5000, 1500), some());
        assertThat(store.deleteAll("alice")).isEqualTo(MemberRunStore.MAX_RUNS);
    }

    @Test
    void theScriptForTheDatabaseMakesTheSameTable() throws Exception {
        String columns = "select column_name from information_schema.columns where table_name = 'member_run' order by ordinal_position";
        List<String> made = db.queryForList(columns, String.class);
        db.execute("drop table member_run");
        db.execute(java.nio.file.Files.readString(java.nio.file.Path.of("db/member_run.sql")).replaceAll("(?m)^--.*$", ""));
        assertThat(db.queryForList(columns, String.class)).isEqualTo(made).hasSize(17);
    }

    private static JsonNode hr(Map<String, Object> run) {
        return ((JsonNode) run.get("segments")).get(0).get("hr");
    }

    @Test
    void aTableFromBeforeTheFiguresGetsItsColumns() {
        db.execute("drop table member_run");
        db.execute("create table member_run (id uuid primary key, subject varchar(64) not null, source_id varchar(64) not null, activity varchar(40) not null, day date not null, distance_m double precision not null, duration_s double precision not null, ascent_m double precision, route text not null, shared boolean default false not null, unique (subject, source_id))");
        store.createTable();
        store.save("alice", run("k1", 5000, 1500), java.util.Optional.empty());
        assertThat(store.withoutRoute("alice")).hasSize(1);
    }

    @Test
    void aWorkoutWithoutAMapCountsInTheFiguresButIsNeverAMapNorShared() {
        UUID id = store.save("alice", run("k1", 5000, 1500), java.util.Optional.empty());
        assertThat(store.list("alice")).isEmpty();
        assertThat(store.withoutRoute("alice")).singleElement().satisfies(r -> assertThat(r).containsEntry("id", id.toString()));
        assertThat(store.withoutRoute("bob")).isEmpty();
        assertThat(store.own("alice", id)).isEmpty();
        assertThat(store.share("alice", id, true)).isFalse();
        assertThat(store.shared(id)).isEmpty();
        assertThat(store.delete("alice", id)).isTrue();
    }

    @Test
    void figuresAreCountedFromThisMembersWorkoutsOnly() {
        LocalDate today = LocalDate.of(2026, 12, 20);
        store.save("alice", run("k1", 5000, 1500), some());
        store.save("alice", run("k2", 10000, 3600, 7), java.util.Optional.empty());
        store.save("bob", run("k3", 42195, 15000), some());
        var mine = (RunningStats.Summary) store.stats("alice", today).get("running");
        assertThat(mine.runs()).isEqualTo(2);
        assertThat(mine.totalKm()).isEqualTo(15.0);
        assertThat(mine.thisWeekKm()).isEqualTo(5.0);
        assertThat((List<?>) store.stats("alice", today).get("workouts")).hasSize(2);
        assertThat(((RunningStats.Summary) store.stats("carol", today).get("running")).runs()).isZero();
    }

    @Test
    void hikesCountInTheWeekAndOtherSportsInTheActivities() {
        LocalDate day = LocalDate.of(2026, 12, 19);
        var rows = List.of(row("Running", day, 5000, 1500), row("Hiking", day, 8000, 9000), row("Cycling", day, 20000, 3600), row("Cycling", day.minusDays(1), 10000, 1800));
        var stats = MemberStats.of(rows, day);
        assertThat(((RunningStats.Summary) stats.get("running")).thisWeekKm()).isEqualTo(13.0);
        assertThat(((Map<?, ?>) stats.get("other")).get("activities")).asList().first().satisfies(a -> assertThat((Map<Object, Object>) a).containsEntry("activity", "Cycling").containsEntry("sessions", 2).containsEntry("km", 30.0).containsEntry("hours", 1.5));
    }

    private static MemberStats.Row row(String activity, LocalDate day, double metres, double seconds) {
        return new MemberStats.Row(activity, day, metres, seconds, null, null, null, null, null, null, null, null);
    }
}
