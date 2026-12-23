package tw.com.tymbackend.module.health;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tw.com.tymbackend.core.config.http.WebConfig;
import tw.com.tymbackend.core.config.security.SecurityConfig;
import tw.com.tymbackend.module.palais.PalaisReadGuard;

@WebMvcTest(HealthDataController.class)
@ContextConfiguration(classes = { HealthDataController.class, TcxUpload.class, SecurityConfig.class, WebConfig.class })
@TestPropertySource(properties = {
        "keycloak.auth-server-url=http://localhost:1/auth", "keycloak.realm=test", "project.env=platform",
        "health-data.ingest-token=ingest-secret"
})
class HealthDataSecurityWebTest {
    private static final String WORKOUT = "[{\"sourceId\":\"" + "a".repeat(64)
            + "\",\"activity\":\"Running\",\"day\":\"2026-11-01\",\"distanceM\":5000,\"durationS\":1500}]";
    private static final String DAILY = "[{\"metric\":\"HeartRate\",\"day\":\"2026-11-01\",\"unit\":\"count/min\",\"average\":60,\"samples\":3}]";

    @Autowired private MockMvc mvc;
    @MockBean private HealthDataStore store;
    @MockBean private PalaisReadGuard guard;
    @MockBean private MemberRunStore members;

    @Test
    void writesNeedTheIngestToken() throws Exception {
        for (String[] call : new String[][]{{"/health-data/workouts", WORKOUT}, {"/health-data/daily", DAILY}}) {
            mvc.perform(post(call[0]).contentType(MediaType.APPLICATION_JSON).content(call[1])).andExpect(status().isUnauthorized());
            mvc.perform(post(call[0]).header("X-Health-Token", "nope").contentType(MediaType.APPLICATION_JSON).content(call[1]))
                    .andExpect(status().isUnauthorized());
            verifyNoInteractions(store);
        }
        mvc.perform(post("/health-data/workouts").header("X-Health-Token", "ingest-secret")
                .contentType(MediaType.APPLICATION_JSON).content(WORKOUT)).andExpect(status().isOk());
        mvc.perform(post("/health-data/daily").header("X-Health-Token", "ingest-secret")
                .contentType(MediaType.APPLICATION_JSON).content(DAILY)).andExpect(status().isOk());
        verify(store).saveWorkouts(anyList());
        verify(store).saveDaily(anyList());
    }

    @Test
    void shortcutLinesNeedTheTokenAndAreValidated() throws Exception {
        String lines = "StepCount,2026/11/15 00:04,8912 count\nFlightsClimbed,2026/11/15 00:04,12 count";
        mvc.perform(post("/health-data/daily-lines").contentType(MediaType.TEXT_PLAIN).content(lines)).andExpect(status().isUnauthorized());
        mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "nope").contentType(MediaType.TEXT_PLAIN).content(lines))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(store);
        for (MediaType type : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON, MediaType.APPLICATION_FORM_URLENCODED)) {
            mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret").contentType(type).content(lines))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.saved").value(2));
        }
        // A container that parsed the form already leaves the text as a parameter name.
        mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("StepCount,2026/11/15 00:04,8,912 count", "")).andExpect(status().isOk()).andExpect(jsonPath("$.data.saved").value(1));
        verify(store, times(3)).saveDaily(argThat(rows -> rows.size() == 2));
        verify(store).saveDaily(argThat(rows -> rows.size() == 1 && rows.get(0).total() == 8912));
        for (String bad : List.of("StepCount,昨天,1 count", "", "StepCount,2026-11-15,1 furlong")) {
            mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret")
                    .contentType(MediaType.TEXT_PLAIN).content(bad)).andExpect(status().isBadRequest());
        }
        verify(store, times(4)).saveDaily(anyList());
    }

    @Test
    void backendAnswersAllowedTcxPreflightWithoutRequiringAToken() throws Exception {
        mvc.perform(options("/health-data/workout-tcx")
                .header("Origin", "https://tymultiverse.cc")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "X-Health-Token"))
                .andExpect(status().isOk())
                .andExpect(header().stringValues("Access-Control-Allow-Origin", "https://tymultiverse.cc"));
        verifyNoInteractions(store);
    }

    @Test
    void backendRejectsAnUnapprovedTcxPreflightOrigin() throws Exception {
        mvc.perform(options("/health-data/workout-tcx")
                .header("Origin", "https://unauthorized.example")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "X-Health-Token"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        verifyNoInteractions(store);
    }

    @Test
    void aDoubledPastDayIsReportedAndNotWritten() throws Exception {
        when(store.dailyTotals(anyList())).thenReturn(java.util.Map.of("StepCount|2026-11-15", 4000.0));
        mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret").contentType(MediaType.TEXT_PLAIN)
                        .content("StepCount,2026/11/15 00:04,8912 count"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.saved").value(0)).andExpect(jsonPath("$.data.skipped").value(1))
                .andExpect(jsonPath("$.data.skippedDetails[0]").value(org.hamcrest.Matchers.containsString("StepCount 2026-11-15")));
        verify(store, never()).saveDaily(anyList());
        // A batch whose lines were all skipped still counts as a delivery for that metric.
        verify(store).recordIngest(eq("daily-lines:StepCount"), eq(0), contains("skipped 1"));
    }

    @Test
    void everyMetricGetsItsOwnHeartbeatSoOneSilentFailureShowsUp() throws Exception {
        mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret").contentType(MediaType.TEXT_PLAIN)
                .content("StepCount,2026/11/15 00:04,8912 count\nStepCount,2026/11/16 00:04,5432 count\nFlightsClimbed,2026/11/15 00:04,12 count"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.saved").value(3));
        verify(store).recordIngest("daily-lines:StepCount", 2, "latest 2026-11-16");
        verify(store).recordIngest("daily-lines:FlightsClimbed", 1, "latest 2026-11-15");
        verify(store, never()).recordIngest(eq("daily-lines"), anyInt(), anyString());
    }

    @Test
    void aMetricThatStopsArrivingKeepsItsOldHeartbeat() throws Exception {
        // Only StepCount is sent, so only its row is touched; the others age and show as stale in /overview.
        mvc.perform(post("/health-data/daily-lines").header("X-Health-Token", "ingest-secret").contentType(MediaType.TEXT_PLAIN)
                .content("StepCount,2026/11/15 00:04,8912 count")).andExpect(status().isOk());
        verify(store).recordIngest(eq("daily-lines:StepCount"), eq(1), anyString());
        verify(store, never()).recordIngest(eq("daily-lines:DistanceWalkingRunning"), anyInt(), anyString());
    }

    @Test
    void workoutTcxNeedsTheTokenAndKeepsOnlyTheSummary() throws Exception {
        String tcx = "<?xml version=\"1.0\"?><TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\">"
                + "<Activities><Activity Sport=\"Running\"><Id>2026-11-21T02:00:48.304Z</Id><Lap StartTime=\"2026-11-21T02:00:48.304Z\">"
                + "<TotalTimeSeconds>1800</TotalTimeSeconds><DistanceMeters>5000</DistanceMeters><Calories>300</Calories>"
                + "<Track><Trackpoint><Time>2026-11-21T02:00:48.304Z</Time><DistanceMeters>7</DistanceMeters></Trackpoint></Track>"
                + "</Lap></Activity></Activities></TrainingCenterDatabase>";
        mvc.perform(post("/health-data/workout-tcx").contentType(MediaType.APPLICATION_XML).content(tcx)).andExpect(status().isUnauthorized());
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "nope").content(tcx)).andExpect(status().isUnauthorized());
        verifyNoInteractions(store);
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").contentType(MediaType.APPLICATION_XML).content(tcx))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.saved").value(1))
                .andExpect(jsonPath("$.data.activity").value("Running")).andExpect(jsonPath("$.data.distanceM").value(5000.0));
        verify(store).saveTcx(argThat(rows -> rows.size() == 1 && rows.get(0).workout().energyKcal() == null
                && rows.get(0).workout().distanceM() == 5000 && rows.get(0).workout().durationS() == 1800
                && rows.get(0).detail().kind().equals("Run")));
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content("not a tcx"))
                .andExpect(status().isBadRequest());
        verify(store, times(1)).saveTcx(anyList());
    }

    private static String lapOnlyTcx(String sport, int meters, int seconds) {
        return "<?xml version=\"1.0\"?><TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\">"
                + "<Activities><Activity Sport=\"" + sport + "\"><Id>2026-11-21T02:00:48Z</Id><Lap StartTime=\"2026-11-21T02:00:48Z\">"
                + "<TotalTimeSeconds>" + seconds + "</TotalTimeSeconds><DistanceMeters>" + meters + "</DistanceMeters>"
                + "</Lap></Activity></Activities></TrainingCenterDatabase>";
    }

    @Test
    void aSpeedThatCannotBeRealIsRefusedWhileARideAtTheSameSpeedIsStored() throws Exception {
        // 30 km/h: impossible for a run, normal for a ride.
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").contentType(MediaType.APPLICATION_XML)
                        .content(lapOnlyTcx("Running", 30_000, 3600)))
                .andExpect(status().isBadRequest());
        verify(store, never()).saveTcx(anyList());
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").contentType(MediaType.APPLICATION_XML)
                        .content(lapOnlyTcx("Biking", 30_000, 3600)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.kind").value("Ride"));
        verify(store, times(1)).saveTcx(anyList());
    }

    @Test
    void theRefusalSaysWhyAndRunHistoryComesFromTheSameSportOnly() throws Exception {
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").contentType(MediaType.APPLICATION_XML)
                        .content(lapOnlyTcx("Running", 40_000, 3600)))
                .andExpect(status().isBadRequest())
                .andExpect(status().reason(org.hamcrest.Matchers.containsString("跑步")));
        verify(store).movingSpeedsKmh("Running");
    }

    @Test
    void rejectsInvalidRows() throws Exception {
        for (String body : List.of(WORKOUT.replace("1500", "0"), WORKOUT.replace("5000", "-1"),
                WORKOUT.replace("2026-11-01", "2999-01-01"), WORKOUT.replace("Running", "x;y"))) {
            mvc.perform(post("/health-data/workouts").header("X-Health-Token", "ingest-secret")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(store);
    }

    @Test
    void runningAndTheDailyActivityTotalsArePublicButHeartRateAndTheRestAreNot() throws Exception {
        mvc.perform(get("/health-data/summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.running.weeks.length()").value(12))
                .andExpect(jsonPath("$.data.other.series").isArray())
                .andExpect(jsonPath("$.data.workouts").isArray())
                .andExpect(jsonPath("$.data.runDetails").isArray())
                .andExpect(jsonPath("$.data.length()").value(5));
        verify(store).workoutsSince(any());
        verify(store).runDetailsSince(any(), eq(8));
        verify(store).series(argThat(metrics -> metrics.contains("StepCount") && metrics.contains("FlightsClimbed") && !metrics.contains("HeartRate")), any());
        for (String path : List.of("/health-data/overview", "/health-data/metrics", "/health-data/daily?metric=HeartRate")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).with(user("member"))).andExpect(status().isForbidden());
            mvc.perform(get(path).with(user("checker").roles("palais-checker"))).andExpect(status().isOk());
            mvc.perform(get(path).with(user("owner").roles("manage-users"))).andExpect(status().isOk());
        }
    }

    @Test
    void summaryAlsoCarriesTwelveWeeksOfDailyStepsAndDistanceForTheWalkingTab() throws Exception {
        mvc.perform(get("/health-data/summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.other.walkSeries").isArray());
        verify(store).series(eq(List.of("StepCount", "DistanceWalkingRunning")),
                eq(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Taipei")).minusWeeks(12)));
    }

    @Test
    void revokedCheckerIsRefusedEvenWithAnOldToken() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(guard).require(any());
        mvc.perform(get("/health-data/overview").with(user("checker").roles("palais-checker"))).andExpect(status().isForbidden());
        verify(store, never()).overview(any());
    }

    static String runTcx(int seconds) {
        return tcx("Running", seconds, 3);
    }

    private static String tcx(String sport, int seconds, double metresPerSecond) {
        StringBuilder points = new StringBuilder();
        for (int i = 0; i <= seconds; i++) {
            points.append("<Trackpoint><Time>").append(java.time.Instant.parse("2026-11-21T02:00:00Z").plusSeconds(i))
                    .append("</Time><Position><LatitudeDegrees>10.0</LatitudeDegrees><LongitudeDegrees>").append(20 + metresPerSecond * i / 109_630)
                    .append("</LongitudeDegrees></Position><AltitudeMeters>5</AltitudeMeters><DistanceMeters>").append(metresPerSecond * i)
                    .append("</DistanceMeters></Trackpoint>");
        }
        return "<TrainingCenterDatabase><Activities><Activity Sport=\"" + sport + "\"><Id>2026-11-21T02:00:00Z</Id><Lap><TotalTimeSeconds>" + seconds
                + "</TotalTimeSeconds><DistanceMeters>" + metresPerSecond * seconds + "</DistanceMeters><Track>" + points + "</Track></Lap></Activity></Activities></TrainingCenterDatabase>";
    }

    @Test
    void aRunUploadStoresOnlyTheTrimmedRoute() throws Exception {
        when(store.saveTcx(anyList())).thenReturn(List.of("key"));
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content(runTcx(1000)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.route").value("saved"));
        verify(store).saveRoute(eq("key"), argThat(r -> r.segments().get(0).d().get(0) >= 300));
    }

    @Test
    void hikesAndOtherOutdoorFilesGetARouteButRidesDoNot() throws Exception {
        when(store.saveTcx(anyList())).thenReturn(List.of("key"));
        for (var sport : List.of("Hiking", "Other")) {
            mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content(tcx(sport, 2400, 1.2)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.route").value("saved"));
        }
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content(tcx("Biking", 2400, 1.2)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.route").value("none"));
        verify(store, org.mockito.Mockito.times(2)).saveRoute(eq("key"), any());
    }

    @Test
    void aRouteThatCannotBeStoredNeverLosesTheWorkout() throws Exception {
        when(store.saveTcx(anyList())).thenReturn(List.of("key"));
        doThrow(new IllegalStateException("no table")).when(store).saveRoute(any(), any());
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content(runTcx(1000)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.route").value("failed"));
        verify(store).saveTcx(anyList());
    }

    @Test
    void routesArePublicToReadButNeedTheTokenToDelete() throws Exception {
        var id = java.util.UUID.randomUUID();
        when(store.routes()).thenReturn(List.of(java.util.Map.of("id", id.toString(), "day", "2026-11-21")));
        when(store.route(id)).thenReturn(java.util.Optional.of(java.util.Map.of("id", id.toString(), "segments", List.of())));
        mvc.perform(get("/health-data/routes")).andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id.toString()));
        mvc.perform(get("/health-data/routes/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.data.segments").isArray());
        mvc.perform(get("/health-data/routes/" + java.util.UUID.randomUUID())).andExpect(status().isNotFound());
        var delete = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/health-data/routes/" + id);
        mvc.perform(delete).andExpect(status().isUnauthorized());
        verify(store, never()).deleteRoute(any());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/health-data/routes/" + id)
                .header("X-Health-Token", "ingest-secret")).andExpect(status().isOk());
        verify(store).deleteRoute(id);
    }
}
