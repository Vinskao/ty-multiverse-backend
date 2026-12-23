package tw.com.tymbackend.module.health;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Coordinates are invented: a straight line east along latitude 10. */
class RunRouteTest {
    private static final double M_PER_DEG = 111_320 * Math.cos(Math.toRadians(10));

    private static double lon(double metres) {
        return 20 + metres / M_PER_DEG;
    }

    /** One point per second at 3 m/s. */
    private static List<RunRoute.Point> line(int metres) {
        List<RunRoute.Point> points = new ArrayList<>();
        for (int s = 0; s * 3 <= metres; s++) {
            points.add(new RunRoute.Point(1_000_000 + s, s * 3, 10, lon(s * 3), 50 + s * 0.1, 140));
        }
        return points;
    }

    private static List<RunRoute.Zone> zone(double metres, double radius) {
        return List.of(new RunRoute.Zone(10, lon(metres), radius));
    }

    @Test
    void keepsTheWholeRunFromItsStartToItsFinish() {
        var route = RunRoute.of(line(3000), List.of()).orElseThrow();
        var only = route.segments().get(0);
        assertEquals(1, route.segments().size());
        assertEquals(0, only.d().get(0));
        assertEquals(3000, only.d().get(only.d().size() - 1), "the finish line, although it is less than 10 m after the point before it");
        assertEquals(lon(0), only.lon().get(0), 1e-5);
        assertEquals(lon(3000), only.lon().get(only.lon().size() - 1), 1e-5);
    }

    @Test
    void timeIsRelativeSoTheClockTimeIsNeverStored() {
        var t = RunRoute.of(line(3000), List.of()).orElseThrow().segments().get(0).t();
        assertEquals(0, t.get(0));
        assertEquals(1000, t.get(t.size() - 1));
    }

    @Test
    void keepsAboutOnePointEveryTenMetres() {
        int size = RunRoute.of(line(3000), List.of()).orElseThrow().segments().get(0).t().size();
        assertTrue(size >= 240 && size <= 305, "size " + size);
    }

    @Test
    void aPrivateZoneInTheMiddleBreaksTheLineInsteadOfBridgingIt() {
        var route = RunRoute.of(line(3000), zone(1500, 200)).orElseThrow();
        assertEquals(2, route.segments().size());
        for (var s : route.segments()) {
            for (double x : s.lon()) {
                assertTrue(Math.abs(x - lon(1500)) * M_PER_DEG >= 195);
            }
        }
    }

    @Test
    void shortRunsAndRunsWithoutPositionsHaveNoRoute() {
        assertTrue(RunRoute.of(line(90), List.of()).isEmpty(), "started by mistake");
        assertTrue(RunRoute.of(line(400), List.of()).isPresent(), "one lap of a track is a run");
        assertTrue(RunRoute.of(List.of(), List.of()).isEmpty());
        assertTrue(RunRoute.of(line(3000), zone(1500, 5000)).isEmpty(), "a zone over the whole run leaves nothing");
    }

    @Test
    void aGpsJumpIsDropped() {
        var points = line(3000);
        points.set(500, new RunRoute.Point(1_000_500, 1500, 11, lon(1500), 50, 140));
        for (var s : RunRoute.of(points, List.of()).orElseThrow().segments()) {
            assertTrue(s.lat().stream().allMatch(v -> Math.abs(v - 10) < 0.001));
        }
    }

    @Test
    void readsZonesAndRefusesUnreadableOnesInsteadOfIgnoringThem() {
        assertEquals(List.of(), RunRoute.zones(" "));
        assertEquals(List.of(new RunRoute.Zone(10.5, 20.25, 500), new RunRoute.Zone(1, 2, 300)), RunRoute.zones("10.5,20.25,500; 1,2,300"));
        for (String bad : List.of("10,20", "a,b,c", "100,20,500", "10,20,-1", "NaN,20,500")) {
            assertThrows(IllegalArgumentException.class, () -> RunRoute.zones(bad), bad);
        }
    }
}
