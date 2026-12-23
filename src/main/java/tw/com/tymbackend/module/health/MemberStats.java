package tw.com.tymbackend.module.health;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One member's workouts turned into the answer of /health-data/summary, so the page draws a member's figures and the founder's with
 * the same code. The daily totals (steps, energy) are empty: a member only sends workouts.
 */
final class MemberStats {
    private static final int DETAILS = 8;

    private MemberStats() {}

    record Row(String activity, LocalDate day, double metres, double seconds, Double ascentM, Double movingS, Double movingM,
               Double best1kS, Double best5kS, Double avgHr, Double maxHr, JsonNode profile) {
        /** A watch left running: the same rule as the founder's figures (HealthDataStore.runs). */
        private boolean leftRunning() {
            return movingS != null && movingM != null && seconds > TcxTrack.PAUSE_RATIO * movingS;
        }

        double statMetres() {
            return leftRunning() ? movingM : metres;
        }

        double statSeconds() {
            return leftRunning() ? movingS : seconds;
        }
    }

    static Map<String, Object> of(List<Row> rows, LocalDate today) {
        return Map.of("running", RunningStats.of(runs(rows, "Running"), runs(rows, "Hiking"), today),
                "records", RunningRecords.of(entries(rows, "Running"), entries(rows, "Hiking"), today),
                "other", Map.of("activities", activities(rows), "metrics", List.of(), "series", List.of(), "walkSeries", List.of()),
                "workouts", rows.stream().filter(r -> !r.day().isBefore(today.minusWeeks(53))).sorted(Comparator.comparing(Row::day)).map(MemberStats::workout).toList(),
                "runDetails", rows.stream().filter(r -> "Running".equals(r.activity()) && r.profile() != null && !r.day().isBefore(today.minusDays(120)))
                        .sorted(Comparator.comparing(Row::day).reversed()).limit(DETAILS).map(MemberStats::detail).toList());
    }

    private static List<RunningStats.Run> runs(List<Row> rows, String activity) {
        return rows.stream().filter(r -> activity.equals(r.activity()) && r.metres() > 0)
                .map(r -> new RunningStats.Run(r.day(), r.statMetres(), r.statSeconds())).toList();
    }

    private static List<RunningRecords.Entry> entries(List<Row> rows, String activity) {
        return rows.stream().filter(r -> activity.equals(r.activity()) && r.metres() > 0)
                .map(r -> new RunningRecords.Entry(r.day(), r.statMetres(), r.statSeconds(), r.ascentM(), r.best1kS(), r.best5kS(), r.avgHr())).toList();
    }

    private static List<Map<String, Object>> activities(List<Row> rows) {
        return rows.stream().filter(r -> !"Running".equals(r.activity())).collect(Collectors.groupingBy(Row::activity)).entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<String, List<Row>> e) -> -e.getValue().size()).thenComparing(Map.Entry::getKey))
                .map(e -> Map.<String, Object>of("activity", e.getKey(), "sessions", e.getValue().size(),
                        "km", e.getValue().stream().mapToDouble(Row::metres).sum() / 1000, "hours", e.getValue().stream().mapToDouble(Row::seconds).sum() / 3600)).toList();
    }

    private static Map<String, Object> workout(Row r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activity", r.activity());
        out.put("day", r.day().toString());
        out.put("km", r.statMetres() / 1000);
        out.put("seconds", r.statSeconds());
        out.put("ascentM", r.ascentM());
        out.put("best5kSeconds", r.best5kS());
        return out;
    }

    private static Map<String, Object> detail(Row r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", r.day().toString());
        out.put("km", r.metres() / 1000);
        out.put("seconds", r.seconds());
        out.put("avgHr", r.avgHr());
        out.put("maxHr", r.maxHr());
        out.put("ascentM", r.ascentM());
        out.put("profile", r.profile());
        return out;
    }
}
