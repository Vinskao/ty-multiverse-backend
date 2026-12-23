package tw.com.tymbackend.module.health;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs of signed-in members (docs/MY_RUNS.md), kept apart from the founder's health_workout so neither can appear in the other's
 * numbers. Every query names the member's Keycloak subject; only {@link #shared} reads without it, and only what was shared.
 */
@Repository
class MemberRunStore {
    static final int MAX_RUNS = 200;

    static final class Full extends RuntimeException {}

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(MemberRunStore.class);
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String COLUMNS = """
            select cast(id as varchar) as "id", cast(day as varchar) as "day", distance_m / 1000 as "km", duration_s as "seconds",
              ascent_m as "ascentM", activity as "activity", shared as "shared"
            """;

    private static final List<String> DETAILS = List.of("moving_s", "moving_m", "best_1k_s", "best_5k_s", "avg_hr", "max_hr", "profile");

    private final JdbcTemplate db;

    MemberRunStore(JdbcTemplate db) {
        this.db = db;
    }

    /** Same statements as db/member_run.sql. The site starts without the table too; then only /my-runs fails. */
    @EventListener(ApplicationReadyEvent.class)
    void createTable() {
        try {
            db.execute("""
                    create table if not exists member_run (
                        id uuid primary key,
                        subject varchar(64) not null,
                        source_id varchar(64) not null,
                        activity varchar(40) not null,
                        day date not null,
                        distance_m double precision not null,
                        duration_s double precision not null,
                        ascent_m double precision,
                        route text,
                        shared boolean default false not null,
                        unique (subject, source_id)
                    )""");
            // Added 2026-12-24 for the member's own figures; a workout without a map (treadmill, bicycle) keeps no route.
            db.execute("alter table member_run alter column route drop not null");
            for (String column : DETAILS) {
                db.execute("alter table member_run add column if not exists " + column + (column.equals("profile") ? " text" : " double precision"));
            }
            db.execute("create table if not exists member_phone_key (subject varchar(64) primary key, key_hash varchar(64) not null unique, created_at timestamp default current_timestamp not null)");
        } catch (RuntimeException failed) {
            LOG.error("member_run table is missing and could not be created; apply db/member_run.sql", failed);
        }
    }

    /** The same run sent again updates its row and keeps its id and whether it is shared. */
    @Transactional
    UUID save(String subject, HealthTcx.Parsed parsed, Optional<RunRoute> route) {
        var workout = parsed.workout();
        double metres = workout.distanceM() == null ? 0 : workout.distanceM();
        List<HealthWorkoutMatch.Known> known = db.query(
                "select source_id, distance_m, duration_s from member_run where subject = ? and day = ? and activity = ?",
                (row, n) -> new HealthWorkoutMatch.Known(row.getString(1), row.getDouble(2), row.getDouble(3)),
                subject, Date.valueOf(workout.day()), workout.activity());
        String key = HealthWorkoutMatch.keyFor(workout, known);
        Double ascent = parsed.detail().track().ascentM();
        int updated = db.update("""
                update member_run set day = ?, distance_m = ?, duration_s = ?, ascent_m = ?, route = ? where subject = ? and source_id = ?
                """, Date.valueOf(workout.day()), metres, workout.durationS(), ascent, route.map(MemberRunStore::json).orElse(null), subject, key);
        if (updated == 0) {
            Integer count = db.queryForObject("select count(*) from member_run where subject = ?", Integer.class, subject);
            if (count != null && count >= MAX_RUNS) {
                throw new Full();
            }
            db.update("""
                    insert into member_run(id, subject, source_id, activity, day, distance_m, duration_s, ascent_m, route) values (?,?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), subject, key, workout.activity(), Date.valueOf(workout.day()), metres, workout.durationS(), ascent, route.map(MemberRunStore::json).orElse(null));
        }
        var track = parsed.detail().track();
        db.update("update member_run set moving_s = ?, moving_m = ?, best_1k_s = ?, best_5k_s = ?, avg_hr = ?, max_hr = ?, profile = ? where subject = ? and source_id = ?",
                track.movingS(), track.movingM(), track.best1kS(), track.best5kS(), track.avgHr(), track.maxHr() == null ? null : track.maxHr().doubleValue(),
                HealthDataStore.profileJson(track.profile()), subject, key);
        return db.queryForObject("select id from member_run where subject = ? and source_id = ?", UUID.class, subject, key);
    }

    List<Map<String, Object>> list(String subject) {
        return db.queryForList(COLUMNS + " from member_run where subject = ? and route is not null order by day desc, id", subject);
    }

    /** Workouts kept only for the figures; the page lists them so they can be deleted one by one too. */
    List<Map<String, Object>> withoutRoute(String subject) {
        return db.queryForList(COLUMNS + " from member_run where subject = ? and route is null order by day desc, id", subject);
    }

    /** This member's figures, in the same shape as the founder's public summary. Only for the member: heart rate is included. */
    Map<String, Object> stats(String subject, LocalDate today) {
        return MemberStats.of(db.query("select activity, day, distance_m, duration_s, ascent_m, " + String.join(", ", DETAILS) + " from member_run where subject = ?",
                (row, n) -> new MemberStats.Row(row.getString(1), row.getDate(2).toLocalDate(), row.getDouble(3), row.getDouble(4), number(row, 5), number(row, 6),
                        number(row, 7), number(row, 8), number(row, 9), number(row, 10), number(row, 11), profile(row.getString(12))), subject), today);
    }

    private static Double number(java.sql.ResultSet row, int column) throws java.sql.SQLException {
        double value = row.getDouble(column);
        return row.wasNull() ? null : value;
    }

    private static JsonNode profile(String json) {
        try {
            return json == null ? null : JSON.readTree(json);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    Optional<Map<String, Object>> own(String subject, UUID id) {
        return read(" where subject = ? and id = ? and route is not null", true, subject, id);
    }

    /** What anybody with the address may see: no heart rate. */
    Optional<Map<String, Object>> shared(UUID id) {
        return read(" where id = ? and shared = true and route is not null", false, id);
    }

    boolean share(String subject, UUID id, boolean shared) {
        return db.update("update member_run set shared = ? where subject = ? and id = ? and route is not null", shared, subject, id) > 0;
    }

    boolean delete(String subject, UUID id) {
        return db.update("delete from member_run where subject = ? and id = ?", subject, id) > 0;
    }

    int deleteAll(String subject) {
        return db.update("delete from member_run where subject = ?", subject);
    }

    /** A key for the member's iPhone shortcut. It is shown once; only its hash is kept, and a new one replaces the old one. */
    @Transactional
    String newPhoneKey(String subject) {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String key = "tym_" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        dropPhoneKey(subject);
        db.update("insert into member_phone_key(subject, key_hash) values (?, ?)", subject, hash(key));
        return key;
    }

    Optional<String> phoneKeyOwner(String key) {
        return key == null || key.isBlank() ? Optional.empty()
                : db.queryForList("select subject from member_phone_key where key_hash = ?", String.class, hash(key)).stream().findFirst();
    }

    boolean hasPhoneKey(String subject) {
        return !db.queryForList("select subject from member_phone_key where subject = ?", String.class, subject).isEmpty();
    }

    void dropPhoneKey(String subject) {
        db.update("delete from member_phone_key where subject = ?", subject);
    }

    private static String hash(String key) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Optional<Map<String, Object>> read(String where, boolean heartRate, Object... args) {
        return db.queryForList(COLUMNS + ", route as \"route\" from member_run" + where, args).stream().findFirst().map(row -> {
            Map<String, Object> run = new LinkedHashMap<>(row);
            try {
                JsonNode segments = JSON.readTree((String) run.remove("route")).get("segments");
                if (!heartRate) {
                    for (JsonNode segment : segments) {
                        var empty = JSON.createArrayNode();
                        segment.get("hr").forEach(beat -> empty.addNull());
                        ((ObjectNode) segment).set("hr", empty);
                    }
                }
                run.put("segments", segments);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
            return run;
        });
    }

    private static String json(RunRoute route) {
        try {
            return JSON.writeValueAsString(route);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
