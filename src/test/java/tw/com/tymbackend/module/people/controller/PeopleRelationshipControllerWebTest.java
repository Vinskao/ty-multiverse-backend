package tw.com.tymbackend.module.people.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static tw.com.tymbackend.support.TestAuth.admin;
import static tw.com.tymbackend.support.TestAuth.user;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import tw.com.tymbackend.core.config.security.SecurityConfig;
import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.dto.RelationshipView;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;
import tw.com.tymbackend.module.people.service.PeopleRelationshipService;
import tw.com.tymbackend.module.people.service.RelationshipSyncException;
import tw.com.tymbackend.support.SecuredWebSlice;

@WebMvcTest(PeopleRelationshipController.class)
@ContextConfiguration(classes = { PeopleRelationshipController.class, SecurityConfig.class })
@SecuredWebSlice
class PeopleRelationshipControllerWebTest {

    private static final String BODY = "{\"person\":\"A\",\"other\":\"B\",\"kind\":\"friend\",\"label\":\"好友\",\"lust\":0,\"love\":10,\"friendship\":50}";

    @Autowired MockMvc mvc;
    @MockitoBean PeopleRelationshipService service;

    @Test
    void increment_Should_RequireManageUsers() throws Exception {
        String body = "{\"person\":\"A\",\"other\":\"B\",\"hatred\":5}";
        var endpoint = "/people/relationships/scores/increment";
        mvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(endpoint).with(user()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        when(service.increment("A", "B", new RelationshipScores(0, 0, 0, 5)))
                .thenReturn(new RelationshipScores(0, 0, 0, 12));
        mvc.perform(post(endpoint).with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hatred").value(12));
    }

    @Test
    void get_Should_BePublicAndReturnViews() throws Exception {
        when(service.relationshipsOf("A")).thenReturn(Optional.of(
                List.of(new RelationshipView("B", "friend", "好友", null, 0, 10, 50, 3, "manual"))));
        mvc.perform(get("/people/relationships/A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("B"))
                .andExpect(jsonPath("$.data[0].source").value("manual"))
                .andExpect(jsonPath("$.data[0].friendship").value(50))
                .andExpect(jsonPath("$.data[0].hatred").value(3));
    }

    @Test
    void get_Should_Return404_When_PersonUnknown() throws Exception {
        when(service.relationshipsOf("Ghost")).thenReturn(Optional.empty());
        mvc.perform(get("/people/relationships/Ghost")).andExpect(status().isNotFound());
    }

    @Test
    void put_Should_Return401_When_Anonymous() throws Exception {
        mvc.perform(put("/people/relationships").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void put_Should_Return403_When_PlainUser() throws Exception {
        mvc.perform(put("/people/relationships").with(user()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void put_Should_Return200_When_Admin() throws Exception {
        when(service.upsert(any())).thenReturn(new PeopleRelationship("A", "B", "friend", "好友", null, 0, 10, 50));
        mvc.perform(put("/people/relationships").with(admin()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.other").value("B"));
    }

    @Test
    void put_Should_Return400_When_ServiceRejects() throws Exception {
        when(service.upsert(any())).thenThrow(new IllegalArgumentException("unknown person"));
        mvc.perform(put("/people/relationships").with(admin()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());
    }

    @Test
    void sync_Should_Return401_When_Anonymous() throws Exception {
        mvc.perform(post("/people/relationships/sync").contentType(MediaType.APPLICATION_JSON).content("[" + BODY + "]"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sync_Should_Return403_When_PlainUser() throws Exception {
        mvc.perform(post("/people/relationships/sync").with(user()).contentType(MediaType.APPLICATION_JSON)
                .content("[" + BODY + "]")).andExpect(status().isForbidden());
    }

    @Test
    void sync_Should_ReturnCount_When_Admin() throws Exception {
        when(service.syncAll(any(), eq(false))).thenReturn(1);
        mvc.perform(post("/people/relationships/sync").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("[" + BODY + "]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.synced").value(1));
    }

    @Test
    void sync_Should_PassPruneFlag() throws Exception {
        when(service.syncAll(any(), eq(true))).thenReturn(1);
        mvc.perform(post("/people/relationships/sync?prune=true").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("[" + BODY + "]"))
                .andExpect(status().isOk());
    }

    @Test
    void sync_Should_Return400WithProblems_When_RowsInvalid() throws Exception {
        when(service.syncAll(any(), eq(false)))
                .thenThrow(new RelationshipSyncException(List.of("row 2: unknown person Ghost")));
        mvc.perform(post("/people/relationships/sync").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("[" + BODY + "]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.problems[0]").value("row 2: unknown person Ghost"));
    }

    @Test
    void sync_Should_Return400_When_PruneWithEmptyList() throws Exception {
        when(service.syncAll(any(), eq(true))).thenThrow(new IllegalArgumentException("refusing to prune with an empty list"));
        mvc.perform(post("/people/relationships/sync?prune=true").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("[]")).andExpect(status().isBadRequest());
    }

    @Test
    void delete_Should_Return403_When_PlainUser() throws Exception {
        mvc.perform(delete("/people/relationships?person=A&other=B").with(user()))
                .andExpect(status().isForbidden());
    }

    @Test
    void delete_Should_Return404_When_NothingRemoved() throws Exception {
        when(service.delete("A", "B")).thenReturn(false);
        mvc.perform(delete("/people/relationships?person=A&other=B").with(admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void delete_Should_Return200_When_Removed() throws Exception {
        when(service.delete("A", "B")).thenReturn(true);
        mvc.perform(delete("/people/relationships?person=A&other=B").with(admin()))
                .andExpect(status().isOk());
    }
}
