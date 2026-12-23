package tw.com.tymbackend.module.health;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tw.com.ty.common.response.BackendApiResponse;
import tw.com.tymbackend.module.palais.PalaisReadGuard;

/**
 * Apple Health import. Running statistics and the daily activity totals (steps, distance, flights, exercise, energy) are public. Every other read needs the owner role or a live Palais
 * Checker role; writes need the ingest token.
 */
@RestController
@RequestMapping("/health-data")
public class HealthDataController {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HealthDataController.class);
    private static final int MAX_BATCH = 1000;
    private static final int MAX_BODY = 20_000;
    /** The daily activity totals the shortcuts send; these are public together with the running statistics. */
    private static final List<String> CHARTED = List.of("StepCount", "DistanceWalkingRunning", "FlightsClimbed", "AppleExerciseTime", "ActiveEnergyBurned");
    private static final List<String> WALKING = List.of("StepCount", "DistanceWalkingRunning");
    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");

    private final HealthDataStore store;
    private final byte[] token;
    private final PalaisReadGuard guard;
    private final TcxUpload upload;
    private final MemberRunStore members;

    HealthDataController(HealthDataStore store, PalaisReadGuard guard,
                         TcxUpload upload, MemberRunStore members, @Value("${health-data.ingest-token:}") String token) {
        this.store = store;
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.guard = guard;
        this.upload = upload;
        this.members = members;
    }

    @PostMapping("/workouts")
    public BackendApiResponse<Map<String, Object>> workouts(@RequestHeader(value = "X-Health-Token", required = false) String given,
                                                           @RequestBody List<HealthDataStore.Workout> rows) {
        authorize(given);
        check(rows.size() <= MAX_BATCH);
        for (var r : rows) {
            check(r.sourceId() != null && r.sourceId().matches("[0-9a-f]{64}") && name(r.activity()) && day(r.day())
                    && Double.isFinite(r.durationS()) && r.durationS() > 0 && optional(r.distanceM()) && optional(r.energyKcal()));
        }
        store.saveWorkouts(rows);
        store.recordIngest("apple-export", rows.size(), "workouts");
        return BackendApiResponse.success("saved", Map.of("saved", rows.size()));
    }

    @PostMapping("/daily")
    public BackendApiResponse<Map<String, Object>> daily(@RequestHeader(value = "X-Health-Token", required = false) String given,
                                                        @RequestBody List<HealthDataStore.Daily> rows) {
        authorize(given);
        check(rows.size() <= MAX_BATCH);
        for (var r : rows) {
            check(name(r.metric()) && day(r.day()) && r.unit() != null && r.unit().length() <= 40 && r.samples() > 0
                    && finite(r.total()) && finite(r.average()) && finite(r.minimum()) && finite(r.maximum()));
        }
        store.saveDaily(rows);
        store.recordIngest("apple-export", rows.size(), "daily");
        return BackendApiResponse.success("saved", Map.of("saved", rows.size()));
    }

    /**
     * Plain text from the iPhone Shortcut, one "metric,date,value" line per day (see HealthLines). The raw body is read so any
     * content type works; Spring's own String binding re-encodes a form-typed body (commas become %2C), which is why it is not used.
     */
    @PostMapping("/daily-lines")
    public BackendApiResponse<Map<String, Object>> dailyLines(@RequestHeader(value = "X-Health-Token", required = false) String given,
                                                             HttpServletRequest request) throws IOException {
        authorize(given);
        String body = new String(request.getInputStream().readNBytes(MAX_BODY + 1), StandardCharsets.UTF_8);
        if (body.isBlank()) {
            body = formLines(request);
        }
        check(body.length() <= MAX_BODY);
        List<HealthDataStore.Daily> rows;
        try {
            rows = HealthLines.parse(body, LocalDate.now(ZONE).plusDays(1));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
        check(!rows.isEmpty());
        // A past day that suddenly jumps by half or more looks like a double count; keep the stored value and say so.
        var guarded = DailyGuard.check(rows, store.dailyTotals(rows), LocalDate.now(ZONE));
        if (!guarded.accepted().isEmpty()) {
            store.saveDaily(guarded.accepted());
        }
        recordMetricHeartbeats(rows, guarded.accepted());
        return BackendApiResponse.success("saved", Map.of("saved", guarded.accepted().size(),
                "skipped", guarded.skipped().size(), "skippedDetails", guarded.skipped()));
    }

    /**
     * One heartbeat row per metric ("daily-lines:StepCount"), so a single shortcut that quietly stops shows as stale even while
     * the others keep arriving. A batch whose lines were all skipped still counts as a delivery for that metric.
     */
    private void recordMetricHeartbeats(List<HealthDataStore.Daily> received, List<HealthDataStore.Daily> accepted) {
        for (String metric : received.stream().map(HealthDataStore.Daily::metric).distinct().sorted().toList()) {
            long sent = received.stream().filter(r -> r.metric().equals(metric)).count();
            var saved = accepted.stream().filter(r -> r.metric().equals(metric)).toList();
            String latest = received.stream().filter(r -> r.metric().equals(metric)).map(HealthDataStore.Daily::day)
                    .max(LocalDate::compareTo).map(LocalDate::toString).orElse("-");
            long skipped = sent - saved.size();
            store.recordIngest("daily-lines:" + metric, saved.size(), "latest " + latest + (skipped > 0 ? " skipped " + skipped : ""));
        }
    }

    /**
     * A TCX workout file shared from WorkOutDoors through an iPhone Shortcut (the raw file is the request body). The
     * lap totals and track statistics are kept; for runs also a public route, trimmed first (see RunRoute). A workout already imported from Apple Health is updated in place.
     */
    @PostMapping("/workout-tcx")
    public BackendApiResponse<Map<String, Object>> workoutTcx(@RequestHeader(value = "X-Health-Token", required = false) String given,
                                                             HttpServletRequest request) throws IOException {
        authorize(given);
        return BackendApiResponse.success("saved", upload.store(request.getInputStream()));
    }

    /** Every run or hike that has a route, newest first; the positions are only in the single-run answer. */
    @GetMapping("/routes")
    public BackendApiResponse<List<Map<String, Object>>> routes() {
        return BackendApiResponse.success("路線清單", store.routes());
    }

    /** One of the routes above, or the run of a member who chose to share it (docs/MY_RUNS.md). */
    @GetMapping("/routes/{id}")
    public BackendApiResponse<Map<String, Object>> route(@PathVariable java.util.UUID id) {
        return BackendApiResponse.success("路線", store.route(id).or(() -> members.shared(id)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @DeleteMapping("/routes/{id}")
    public BackendApiResponse<Map<String, Object>> deleteRoute(@RequestHeader(value = "X-Health-Token", required = false) String given,
                                                              @PathVariable java.util.UUID id) {
        authorize(given);
        return BackendApiResponse.success("deleted", Map.of("deleted", store.deleteRoute(id)));
    }

    @GetMapping("/summary")
    public BackendApiResponse<Map<String, Object>> summary() {
        LocalDate today = LocalDate.now(ZONE);
        var other = Map.of("activities", store.activities().stream().filter(a -> !"Running".equals(a.get("activity"))).toList(),
                "metrics", store.overview(today).stream().filter(m -> CHARTED.contains(m.get("metric"))).toList(),
                "series", store.series(CHARTED, today.minusDays(29)),
                // The walking tab's 12 weeks of all-day steps and distance (iPhone), kept apart from the 30-day sparklines.
                "walkSeries", store.series(WALKING, today.minusWeeks(12)));
        return BackendApiResponse.success("跑步摘要", Map.of("running", RunningStats.of(store.runs(), store.hikes(), today),
                "records", RunningRecords.of(store.recordEntries("Running"), store.recordEntries("Hiking"), today), "other", other,
                "workouts", store.workoutsSince(today.minusWeeks(53)),
                "runDetails", store.runDetailsSince(today.minusDays(120), 8)));
    }

    @GetMapping("/overview")
    public BackendApiResponse<Map<String, Object>> overview(Authentication user) {
        guard.require(user);
        return BackendApiResponse.success("健康資料總覽", Map.of("activities", store.activities(),
                "metrics", store.overview(LocalDate.now(ZONE)), "ingest", store.ingestStatus()));
    }

    @GetMapping("/metrics")
    public BackendApiResponse<List<Map<String, Object>>> metrics(Authentication user) {
        guard.require(user);
        return BackendApiResponse.success("指標清單", store.metrics());
    }

    @GetMapping("/daily")
    public BackendApiResponse<List<Map<String, Object>>> daily(Authentication user, @RequestParam String metric) {
        guard.require(user);
        return BackendApiResponse.success("每日資料", store.daily(metric));
    }

    /** A container that already parsed a form body leaves the text as parameter names. */
    private static String formLines(HttpServletRequest request) {
        StringBuilder lines = new StringBuilder();
        request.getParameterMap().forEach((name, values) -> {
            String value = values.length == 0 ? "" : values[0];
            lines.append(name).append(value.isEmpty() ? "" : "=" + value).append('\n');
        });
        return lines.toString();
    }

    private void authorize(String given) {
        if (token.length == 0 || given == null || !MessageDigest.isEqual(token, given.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    private static void check(boolean valid) {
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid health data batch");
        }
    }

    private static boolean name(String value) {
        return value != null && value.matches("[A-Za-z0-9.]{1,120}");
    }

    // One day ahead is allowed: the phone's time zone may be east of Taipei.
    static boolean day(LocalDate value) {
        return value != null && !value.isBefore(EARLIEST) && !value.isAfter(LocalDate.now(ZONE).plusDays(1));
    }

    private static boolean finite(Double value) {
        return value == null || Double.isFinite(value);
    }

    static boolean optional(Double value) {
        return finite(value) && (value == null || value >= 0);
    }
}
