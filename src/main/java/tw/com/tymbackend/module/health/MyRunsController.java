package tw.com.tymbackend.module.health;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tw.com.ty.common.response.BackendApiResponse;

/** The signed-in person's own runs (docs/MY_RUNS.md). Who it is comes only from the verified token, never from the request. */
@RestController
@RequestMapping("/my-runs")
class MyRunsController {
    static final int UPLOADS_PER_HOUR = 30;
    static final double MIN_METRES = 100;
    static final double MIN_SECONDS = 300;

    record Sharing(boolean shared) {}

    private final MemberRunStore members;
    private final HealthDataStore founderStore;
    private final TcxUpload founderUpload;
    private final FounderIdentity founder;
    private final Map<String, Deque<Instant>> uploads = new ConcurrentHashMap<>();

    MyRunsController(MemberRunStore members, HealthDataStore founderStore, TcxUpload founderUpload, FounderIdentity founder) {
        this.members = members;
        this.founderStore = founderStore;
        this.founderUpload = founderUpload;
        this.founder = founder;
    }

    @GetMapping
    BackendApiResponse<Map<String, Object>> list(Authentication user) {
        String subject = subject(user);
        boolean isFounder = founder.matches(user);
        return BackendApiResponse.success("我的跑步", Map.of("founder", isFounder, "runs", isFounder ? founderStore.routes() : members.list(subject),
                "others", isFounder ? List.of() : members.withoutRoute(subject), "phoneKey", !isFounder && members.hasPhoneKey(subject)));
    }

    /** The member's own figures. The founder's are the public /health-data/summary, so there is one set of them. */
    @GetMapping("/stats")
    BackendApiResponse<Map<String, Object>> stats(Authentication user) {
        String subject = subject(user);
        return BackendApiResponse.success("我的活力", founder.matches(user) ? Map.of("founder", true) : members.stats(subject, java.time.LocalDate.now(HealthTcx.ZONE)));
    }

    @GetMapping("/{id}")
    BackendApiResponse<Map<String, Object>> one(Authentication user, @PathVariable UUID id) {
        String subject = subject(user);
        return BackendApiResponse.success("路線", (founder.matches(user) ? founderStore.route(id) : members.own(subject, id)).orElseThrow(MyRunsController::missing));
    }

    @PostMapping
    BackendApiResponse<Map<String, Object>> upload(Authentication user, HttpServletRequest request) throws IOException {
        String subject = subject(user);
        limit(subject);
        if (founder.matches(user)) {
            return BackendApiResponse.success("saved", founderUpload.store(request.getInputStream()));
        }
        return BackendApiResponse.success("saved", saveFor(subject, request));
    }

    /** From the member's own iPhone shortcut. The key names the member and can only add workouts; it is checked before the file is read. */
    @PostMapping("/phone")
    BackendApiResponse<Map<String, Object>> uploadFromPhone(@RequestHeader(name = "X-Upload-Key", required = false) String key, HttpServletRequest request) throws IOException {
        String subject = members.phoneKeyOwner(key == null ? null : key.strip()).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        limit(subject);
        return BackendApiResponse.success("saved", saveFor(subject, request));
    }

    /** The key is in this answer only. The founder's phone already has its own shortcut into the same records. */
    @PostMapping("/phone-key")
    ResponseEntity<BackendApiResponse<Map<String, Object>>> newPhoneKey(Authentication user) {
        String subject = subject(user);
        if (founder.matches(user)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The founder's phone has its own shortcut");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(BackendApiResponse.success("上傳金鑰", Map.of("key", members.newPhoneKey(subject))));
    }

    @DeleteMapping("/phone-key")
    BackendApiResponse<Map<String, Object>> stopPhoneKey(Authentication user) {
        members.dropPhoneKey(subject(user));
        return BackendApiResponse.success("deleted", Map.of("deleted", 1));
    }

    private Map<String, Object> saveFor(String subject, HttpServletRequest request) throws IOException {
        List<HealthTcx.Parsed> rows;
        try {
            rows = HealthTcx.parseDetailed(TcxUpload.capped(request.getInputStream()));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
        var saved = new LinkedHashMap<String, Object>();
        for (var row : rows) {
            var workout = row.workout();
            var track = row.detail().track();
            double metres = workout.distanceM() == null ? 0 : workout.distanceM();
            if (!HealthDataController.day(workout.day()) || !Double.isFinite(metres) || !Double.isFinite(workout.durationS()) || workout.durationS() <= 0
                    || HealthPlausibility.check(workout.activity(), metres, track.movingM(), track.movingS(), workout.durationS(), List.of()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unbelievable workout");
            }
            var route = TcxUpload.ROUTE_ACTIVITIES.contains(workout.activity()) ? RunRoute.of(row.path(), List.of()) : java.util.Optional.<RunRoute>empty();
            if (route.isEmpty() && metres < MIN_METRES && workout.durationS() < MIN_SECONDS) {
                continue;   // started by mistake
            }
            try {
                saved.put("id", members.save(subject, row, route).toString());
                saved.put("route", route.isPresent() ? "saved" : "none");
                saved.put("day", workout.day().toString());
                saved.put("activity", workout.activity());
                saved.put("km", Math.round(metres / 10) / 100.0);
            } catch (MemberRunStore.Full full) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Run limit reached");
            }
        }
        if (saved.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Too short");
        }
        return saved;
    }

    @PutMapping("/{id}/sharing")
    BackendApiResponse<Map<String, Object>> share(Authentication user, @PathVariable UUID id, @RequestBody Sharing wanted) {
        found(members.share(subject(user), id, wanted.shared()));
        return BackendApiResponse.success("saved", Map.of("shared", wanted.shared()));
    }

    @DeleteMapping("/{id}")
    BackendApiResponse<Map<String, Object>> delete(Authentication user, @PathVariable UUID id) {
        found(members.delete(subject(user), id));
        return BackendApiResponse.success("deleted", Map.of("deleted", 1));
    }

    @DeleteMapping
    BackendApiResponse<Map<String, Object>> deleteAll(Authentication user) {
        return BackendApiResponse.success("deleted", Map.of("deleted", members.deleteAll(subject(user))));
    }

    private static String subject(Authentication user) {
        if (user instanceof JwtAuthenticationToken jwt && jwt.getToken().getSubject() != null && !jwt.getToken().getSubject().isBlank()) {
            return jwt.getToken().getSubject();
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private void limit(String subject) {
        Instant now = Instant.now();
        Deque<Instant> recent = uploads.computeIfAbsent(subject, key -> new ArrayDeque<>());
        synchronized (recent) {
            while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(Duration.ofHours(1)))) {
                recent.removeFirst();
            }
            if (recent.size() >= UPLOADS_PER_HOUR) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many uploads");
            }
            recent.addLast(now);
        }
    }

    private static void found(boolean any) {
        if (!any) {
            throw missing();
        }
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
