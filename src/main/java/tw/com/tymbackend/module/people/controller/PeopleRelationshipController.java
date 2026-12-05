package tw.com.tymbackend.module.people.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tw.com.ty.common.response.BackendApiResponse;
import tw.com.ty.common.response.ErrorCode;
import tw.com.tymbackend.module.people.domain.dto.RelationshipScores;
import tw.com.tymbackend.module.people.domain.vo.PeopleRelationship;
import tw.com.tymbackend.module.people.service.PeopleRelationshipService;
import tw.com.tymbackend.module.people.service.RelationshipSyncException;

import java.util.List;
import java.util.Map;

/** 讀取公開（與 people 一致）；寫入與刪除由 SecurityConfig 的 PUT/DELETE /people/** 限 manage-users。 */
@RestController
@RequestMapping("/people/relationships")
public class PeopleRelationshipController {

    private final PeopleRelationshipService service;

    public PeopleRelationshipController(PeopleRelationshipService service) {
        this.service = service;
    }

    @GetMapping("/{name}")
    public ResponseEntity<?> of(@PathVariable String name) {
        return service.relationshipsOf(name)
                .<ResponseEntity<?>>map(list -> ResponseEntity.ok(BackendApiResponse.success(list)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(BackendApiResponse.error(ErrorCode.PEOPLE_NOT_FOUND)));
    }

    @PutMapping
    public ResponseEntity<?> upsert(@RequestBody PeopleRelationship body) {
        try {
            return ResponseEntity.ok(BackendApiResponse.success(service.upsert(body)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(BackendApiResponse.error(ErrorCode.PEOPLE_INVALID_INPUT, e.getMessage()));
        }
    }

    /**
     * 試算表 → 資料庫的整批同步（Apps Script 呼叫）。有任何一列不合法就整批不寫，回 400 與逐列原因。
     * {@code prune=true} 才會刪掉不在這批的列。
     */
    @PostMapping("/sync")
    public ResponseEntity<?> sync(@RequestBody List<PeopleRelationship> rows,
            @RequestParam(defaultValue = "false") boolean prune) {
        try {
            return ResponseEntity.ok(BackendApiResponse.success(Map.of("synced", service.syncAll(rows, prune))));
        } catch (RelationshipSyncException e) {
            return ResponseEntity.badRequest().body(new BackendApiResponse<>(false, 400, e.getMessage(),
                    Map.of("problems", e.problems())));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(BackendApiResponse.error(ErrorCode.PEOPLE_INVALID_INPUT, e.getMessage()));
        }
    }

    public record ScoreIncrement(String person, String other, int love, int lust, int friendship, int hatred) {}

    @PostMapping("/scores/increment")
    public ResponseEntity<?> increment(@RequestBody ScoreIncrement body) {
        try {
            var delta = new RelationshipScores(body.love(), body.lust(), body.friendship(), body.hatred());
            return ResponseEntity.ok(BackendApiResponse.success(service.increment(body.person(), body.other(), delta)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(BackendApiResponse.error(ErrorCode.PEOPLE_INVALID_INPUT, e.getMessage()));
        }
    }

    @DeleteMapping
    public ResponseEntity<?> delete(@RequestParam String person, @RequestParam String other) {
        if (!service.delete(person, other)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(BackendApiResponse.error(ErrorCode.PEOPLE_NOT_FOUND));
        }
        return ResponseEntity.ok(BackendApiResponse.success("deleted"));
    }
}
