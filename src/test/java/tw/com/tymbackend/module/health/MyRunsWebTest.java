package tw.com.tymbackend.module.health;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static tw.com.tymbackend.support.TestAuth.admin;
import static tw.com.tymbackend.support.TestAuth.user;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tw.com.tymbackend.core.config.security.SecurityConfig;
import tw.com.tymbackend.module.palais.PalaisReadGuard;

@WebMvcTest({MyRunsController.class, HealthDataController.class})
@ContextConfiguration(classes = {MyRunsController.class, HealthDataController.class, TcxUpload.class, FounderIdentity.class, SecurityConfig.class})
@TestPropertySource(properties = {
        "keycloak.auth-server-url=http://localhost:1/auth", "keycloak.realm=test", "project.env=platform", "health-data.ingest-token=ingest-secret"
})
class MyRunsWebTest {
    private static final UUID ID = UUID.randomUUID();
    @Autowired private MockMvc mvc;
    @MockBean private HealthDataStore founderStore;
    @MockBean private MemberRunStore members;
    @MockBean private PalaisReadGuard guard;

    @org.junit.jupiter.api.BeforeEach
    void forgetTheTableMadeAtStart() {
        clearInvocations(members);
    }

    @Test
    void everythingNeedsASignIn() throws Exception {
        for (var call : List.of(get("/my-runs"), get("/my-runs/stats"), get("/my-runs/" + ID), post("/my-runs").content(HealthDataSecurityWebTest.runTcx(1000)), delete("/my-runs/" + ID), delete("/my-runs"),
                put("/my-runs/" + ID + "/sharing").contentType(MediaType.APPLICATION_JSON).content("{\"shared\":true}"),
                post("/my-runs/phone-key"), delete("/my-runs/phone-key"), post("/my-runs").header("X-Upload-Key", "tym_good").content(HealthDataSecurityWebTest.runTcx(1000)),
                post("/my-runs").header("X-Health-Token", "ingest-secret").content(HealthDataSecurityWebTest.runTcx(1000)))) {
            mvc.perform(call).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(members, founderStore);
    }

    @Test
    void aMemberOnlyReachesTheirOwnRecordsAndNeverTheFounders() throws Exception {
        when(members.list("user-sub")).thenReturn(List.of(Map.of("id", ID.toString())));
        when(members.own("user-sub", ID)).thenReturn(Optional.of(Map.of("id", ID.toString())));
        when(members.save(eq("user-sub"), any(), any())).thenReturn(ID);
        when(members.share("user-sub", ID, true)).thenReturn(true);
        mvc.perform(get("/my-runs").with(user())).andExpect(status().isOk()).andExpect(jsonPath("$.data.founder").value(false)).andExpect(jsonPath("$.data.runs[0].id").value(ID.toString()));
        mvc.perform(get("/my-runs/" + ID).with(user())).andExpect(status().isOk());
        when(members.stats(eq("user-sub"), any())).thenReturn(Map.of("running", Map.of("runs", 2)));
        mvc.perform(get("/my-runs/stats").with(user())).andExpect(status().isOk()).andExpect(jsonPath("$.data.running.runs").value(2));
        mvc.perform(post("/my-runs").with(user()).content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(ID.toString()));
        mvc.perform(put("/my-runs/" + ID + "/sharing").with(user()).contentType(MediaType.APPLICATION_JSON).content("{\"shared\":true}")).andExpect(status().isOk());
        mvc.perform(delete("/my-runs/" + ID).with(user())).andExpect(status().isNotFound());
        mvc.perform(get("/my-runs/" + UUID.randomUUID()).with(user())).andExpect(status().isNotFound());
        verify(members).save(eq("user-sub"), any(), argThat(route -> route.orElseThrow().segments().get(0).d().get(0) < 20));
        verifyNoInteractions(founderStore);
    }

    @Test
    void aPhoneShortcutSavesIntoTheRecordsOfTheKeysOwner() throws Exception {
        when(members.phoneKeyOwner("tym_good")).thenReturn(Optional.of("user-sub"));
        when(members.save(eq("user-sub"), any(), any())).thenReturn(ID);
        mvc.perform(post("/my-runs/phone").header("X-Upload-Key", " tym_good ").content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.route").value("saved")).andExpect(jsonPath("$.data.km").value(3.0)).andExpect(jsonPath("$.data.activity").value("Running"));
        verify(members).save(eq("user-sub"), any(), any());
        mvc.perform(post("/my-runs/phone").header("X-Upload-Key", "tym_wrong").content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isUnauthorized());
        mvc.perform(post("/my-runs/phone").content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isUnauthorized());
        for (var call : List.of(get("/my-runs"), delete("/my-runs"), get("/my-runs/" + ID))) {
            mvc.perform(call.header("X-Upload-Key", "tym_good")).andExpect(status().isUnauthorized());   // the key can only add
        }
        verify(members, times(1)).save(any(), any(), any());
        verifyNoInteractions(founderStore);
    }

    @Test
    void aMemberMakesAndStopsTheirOwnPhoneKeyAndTheFounderKeepsTheExistingShortcut() throws Exception {
        when(members.newPhoneKey("user-sub")).thenReturn("tym_new");
        mvc.perform(post("/my-runs/phone-key").with(user())).andExpect(status().isOk()).andExpect(jsonPath("$.data.key").value("tym_new"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        mvc.perform(delete("/my-runs/phone-key").with(user())).andExpect(status().isOk());
        verify(members).dropPhoneKey("user-sub");
        when(members.hasPhoneKey("user-sub")).thenReturn(true);
        mvc.perform(get("/my-runs").with(user())).andExpect(jsonPath("$.data.phoneKey").value(true));
        mvc.perform(post("/my-runs/phone-key").with(admin())).andExpect(status().isConflict());
        verify(members, times(1)).newPhoneKey(any());
    }

    @Test
    void theFoundersWebsiteAccountAndPhoneWorkOnTheSameRecords() throws Exception {
        when(founderStore.saveTcx(anyList())).thenReturn(List.of("key"));
        when(founderStore.routes()).thenReturn(List.of(Map.of("id", ID.toString())));
        mvc.perform(post("/health-data/workout-tcx").header("X-Health-Token", "ingest-secret").content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isOk());
        mvc.perform(post("/my-runs").with(admin()).content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isOk()).andExpect(jsonPath("$.data.route").value("saved"));
        verify(founderStore, times(2)).saveTcx(argThat(rows -> rows.get(0).workout().distanceM() == 3000));
        verify(founderStore, times(2)).saveRoute(eq("key"), any());
        mvc.perform(get("/my-runs").with(admin())).andExpect(jsonPath("$.data.founder").value(true)).andExpect(jsonPath("$.data.runs.length()").value(1));
        mvc.perform(get("/my-runs/stats").with(admin())).andExpect(jsonPath("$.data.founder").value(true));
        verifyNoInteractions(members);
    }

    @Test
    void oneAccountCanBeNamedAsTheFounder() {
        var owner = new TestingAuthenticationToken("owner-id", "", "ROLE_manage-users");
        var helper = new TestingAuthenticationToken("helper-id", "", "ROLE_manage-users");
        org.assertj.core.api.Assertions.assertThat(new FounderIdentity("owner-id").matches(owner)).isTrue();
        org.assertj.core.api.Assertions.assertThat(new FounderIdentity("owner-id").matches(helper)).isFalse();
        org.assertj.core.api.Assertions.assertThat(new FounderIdentity("").matches(new TestingAuthenticationToken("m", "", "ROLE_user"))).isFalse();
    }

    @Test
    void aFileThatCannotBecomeAMapSaysWhy() throws Exception {
        mvc.perform(post("/my-runs").with(user()).content("not a tcx")).andExpect(status().isBadRequest());
        mvc.perform(post("/my-runs").with(user()).content(HealthDataSecurityWebTest.runTcx(25))).andExpect(status().isUnprocessableEntity());   // 75 m: started by mistake
        when(members.save(any(), any(), any())).thenThrow(new MemberRunStore.Full());
        mvc.perform(post("/my-runs").with(user()).content(HealthDataSecurityWebTest.runTcx(1000))).andExpect(status().isConflict());
    }

    @Test
    void aSharedMemberRunOpensAtThePublicAddressAndAPrivateOneDoesNot() throws Exception {
        when(members.shared(ID)).thenReturn(Optional.of(Map.of("id", ID.toString())));
        mvc.perform(get("/health-data/routes/" + ID)).andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(ID.toString()));
        mvc.perform(get("/health-data/routes/" + UUID.randomUUID())).andExpect(status().isNotFound());
        verify(members, never()).own(any(), any());
    }
}
