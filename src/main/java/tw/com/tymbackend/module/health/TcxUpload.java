package tw.com.tymbackend.module.health;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Stores a TCX file as the founder's own workout: from the phone Shortcut (ingest token) or from /my-runs when the founder is signed in. */
@Component
class TcxUpload {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TcxUpload.class);
    static final long MAX_TCX = 30L * 1024 * 1024;
    /** On foot, outdoors: runs and hikes get a public route. "Other" is what some apps call a hike in TCX. Rides are left out (far longer, and the same trimming would not hide much). */
    static final List<String> ROUTE_ACTIVITIES = List.of("Running", "Hiking", "Other");

    private final HealthDataStore store;
    private final List<RunRoute.Zone> privateZones;

    TcxUpload(HealthDataStore store, @Value("${health-data.route-private-zones:${HEALTH_ROUTE_PRIVATE_ZONES:}}") String privateZones) {
        this.store = store;
        this.privateZones = RunRoute.zones(privateZones);
    }

    Map<String, Object> store(InputStream body) throws IOException {
        List<HealthTcx.Parsed> rows;
        try {
            rows = HealthTcx.parseDetailed(capped(body));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
        if (!rows.stream().allMatch(r -> HealthDataController.day(r.workout().day()) && HealthDataController.optional(r.workout().distanceM()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid health data batch");
        }
        // A speed that cannot be real (a GPS jump) is refused, not stored. A real workout that merely has a bad timer is kept.
        for (var row : rows) {
            var w = row.workout();
            var refused = HealthPlausibility.check(w.activity(), w.distanceM() == null ? 0 : w.distanceM(), row.detail().track().movingM(),
                    row.detail().track().movingS(), w.durationS(), store.movingSpeedsKmh(w.activity()));
            if (refused.isPresent()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refused.get());
            }
        }
        String route = saveRoutes(rows, store.saveTcx(rows));
        var first = rows.get(0).workout();
        var track = rows.get(0).detail().track();
        store.recordIngest("workout-tcx", rows.size(), first.activity() + " " + first.day());
        // The Shortcut shows this as a notification, so the numbers worth eyeballing are in it.
        var result = new java.util.LinkedHashMap<String, Object>();
        result.put("saved", rows.size());
        result.put("activity", first.activity());
        result.put("kind", rows.get(0).detail().kind());
        result.put("day", first.day().toString());
        result.put("distanceM", first.distanceM());
        result.put("durationS", first.durationS());
        result.put("movingS", track.movingS() == null ? null : Math.round(track.movingS()));
        result.put("movingM", track.movingM() == null ? null : Math.round(track.movingM()));
        result.put("avgHr", track.avgHr() == null ? null : Math.round(track.avgHr()));
        result.put("maxHr", track.maxHr());
        result.put("ascentM", track.ascentM() == null ? null : Math.round(track.ascentM()));
        result.put("route", route);
        return result;
    }

    static InputStream capped(InputStream body) {
        return new CappedInput(body, MAX_TCX);
    }

    /** Best effort: the workout is already saved, so a route problem is reported in the answer instead of failing the upload. */
    private String saveRoutes(List<HealthTcx.Parsed> rows, List<String> keys) {
        String result = "none";
        for (int i = 0; i < Math.min(rows.size(), keys.size()); i++) {
            var row = rows.get(i);
            var route = ROUTE_ACTIVITIES.contains(row.workout().activity()) ? RunRoute.of(row.path(), privateZones) : java.util.Optional.<RunRoute>empty();
            if (route.isEmpty()) {
                continue;
            }
            try {
                store.saveRoute(keys.get(i), route.get());
                result = "failed".equals(result) ? result : "saved";
            } catch (RuntimeException failed) {
                LOG.error("Run route was not stored", failed);
                result = "failed";
            }
        }
        return result;
    }

    /** Streams the upload but refuses anything over the limit, so a huge body cannot fill the pod's memory. */
    private static final class CappedInput extends java.io.FilterInputStream {
        private long left;

        CappedInput(java.io.InputStream in, long limit) {
            super(in);
            this.left = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                spend(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            int n = super.read(buffer, off, len);
            if (n > 0) {
                spend(n);
            }
            return n;
        }

        private void spend(long n) {
            left -= n;
            if (left < 0) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "TCX 檔案過大");
            }
        }
    }
}
