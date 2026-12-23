package tw.com.tymbackend.module.health;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The route of one run, from its start to its finish. Nothing is cut off by itself: a race starts at the start line, and a cut
 * would falsify it (owner's decision, 2026-12-24). Whoever wants to hide a home starts the recording elsewhere or keeps the run
 * private. Only points inside a private zone the owner has set, and the clock time, are left out before anything is stored.
 */
record RunRoute(List<Segment> segments) {
    /** Shorter recordings were started by mistake. */
    static final double MIN_RUN_M = 100;
    private static final double STEP_M = 10;
    /** A straight line across a longer hole (a private zone, a tunnel) would invent a route, so the line breaks instead. */
    private static final double MAX_GAP_M = 150;
    private static final double MAX_SPEED_MS = 12;

    /** One recorded position: epoch seconds, metres run so far, degrees, altitude (NaN if none) and heart rate (0 if none). */
    record Point(double timeS, double distanceM, double lat, double lon, double altM, int hr) {}

    record Zone(double lat, double lon, double radiusM) {}

    /** Parallel arrays, about every 10 m: seconds and metres since the start of the run, position, altitude, heart rate. */
    record Segment(List<Integer> t, List<Integer> d, List<Double> lat, List<Double> lon, List<Double> alt, List<Integer> hr) {
        Segment() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        private void add(Point p, double startS) {
            t.add((int) Math.round(p.timeS() - startS));
            d.add((int) Math.round(p.distanceM()));
            lat.add(round(p.lat(), 1e5));
            lon.add(round(p.lon(), 1e5));
            alt.add(Double.isNaN(p.altM()) ? null : round(p.altM(), 10));
            hr.add(p.hr() > 0 ? p.hr() : null);
        }
    }

    static Optional<RunRoute> of(List<Point> raw, List<Zone> zones) {
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        double startS = raw.get(0).timeS();
        double endM = raw.stream().mapToDouble(Point::distanceM).max().orElse(0);
        if (endM < MIN_RUN_M) {
            return Optional.empty();
        }
        List<Segment> segments = new ArrayList<>();
        Segment current = null;
        Point seen = null;
        Point kept = null;
        Point skipped = null;
        for (Point p : raw) {
            if (seen != null && (p.timeS() <= seen.timeS() || metres(seen.lat(), seen.lon(), p.lat(), p.lon()) > MAX_SPEED_MS * (p.timeS() - seen.timeS()))) {
                continue; // a GPS jump, or a repeated point where two laps meet
            }
            seen = p;
            if (zones.stream().anyMatch(z -> metres(z.lat(), z.lon(), p.lat(), p.lon()) <= z.radiusM())) {
                current = null;
                skipped = null;
                continue;
            }
            if (current != null && kept != null && p.distanceM() - kept.distanceM() < STEP_M) {
                skipped = p;
                continue;
            }
            if (current == null || metres(kept.lat(), kept.lon(), p.lat(), p.lon()) > MAX_GAP_M) {
                current = new Segment();
                segments.add(current);
            }
            current.add(p, startS);
            kept = p;
            skipped = null;
        }
        if (current != null && skipped != null && skipped.distanceM() > kept.distanceM()) {
            current.add(skipped, startS); // the finish itself, less than a step after the last point
        }
        segments.removeIf(s -> s.t().size() < 2);
        return segments.isEmpty() ? Optional.empty() : Optional.of(new RunRoute(segments));
    }

    /** "lat,lon,radius metres; ..." An unreadable value throws, so a typo can never publish what it was meant to hide. */
    static List<Zone> zones(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split(";")).filter(part -> !part.isBlank()).map(part -> {
            String[] n = part.split(",");
            if (n.length != 3) {
                throw new IllegalArgumentException("Private zones must be lat,lon,radius");
            }
            Zone zone;
            try {
                zone = new Zone(Double.parseDouble(n[0].trim()), Double.parseDouble(n[1].trim()), Double.parseDouble(n[2].trim()));
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("Private zones must be numbers");
            }
            if (!(Math.abs(zone.lat()) <= 90 && Math.abs(zone.lon()) <= 180 && zone.radiusM() > 0 && zone.radiusM() <= 50_000)) {
                throw new IllegalArgumentException("Private zone out of range");
            }
            return zone;
        }).toList();
    }

    private static double metres(double lat1, double lon1, double lat2, double lon2) {
        double y = Math.toRadians(lat2 - lat1);
        double x = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(y / 2), 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(x / 2), 2);
        return 2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static double round(double value, double scale) {
        return Math.round(value * scale) / scale;
    }
}
