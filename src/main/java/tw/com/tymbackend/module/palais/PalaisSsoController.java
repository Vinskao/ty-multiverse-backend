package tw.com.tymbackend.module.palais;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import tw.com.ty.common.response.BackendApiResponse;
import tw.com.tymbackend.module.people.dao.PeopleRepository;

/**
 * Creates sign-in accounts for people who have an email (GET previews, POST applies). New accounts get no role and no
 * password: only the realm defaults. Owner only, with a real Keycloak token — the internal machine token is refused.
 */
@RestController
@RequestMapping("/palais-access/sso-sync")
@ConditionalOnProperty(name = "palais.access.enabled", havingValue = "true")
class PalaisSsoController {
    private final PeopleRepository people;
    private final PalaisKeycloak keycloak;

    PalaisSsoController(PeopleRepository people, PalaisKeycloak keycloak) {
        this.people = people;
        this.keycloak = keycloak;
    }

    @GetMapping
    public ResponseEntity<?> preview(Authentication caller) {
        requireOwner(caller);
        return reply(plan(keycloak.token()));
    }

    @PostMapping
    public ResponseEntity<?> apply(Authentication caller) {
        requireOwner(caller);
        String token = keycloak.token();
        PalaisSsoPlan plan = plan(token);
        var failed = new ArrayList<String>();
        int created = 0;
        int renamed = 0;
        for (PalaisSsoPlan.Entry entry : plan.create()) {
            try {
                keycloak.createUser(keycloak.token(), entry);
                created++;
            } catch (RestClientResponseException e) {
                failed.add(entry.email() + ": HTTP " + e.getStatusCode().value());
            }
        }
        for (PalaisSsoPlan.Entry entry : plan.rename()) {
            try {
                keycloak.setName(keycloak.token(), entry);
                renamed++;
            } catch (RestClientResponseException e) {
                failed.add(entry.email() + ": HTTP " + e.getStatusCode().value());
            }
        }
        return reply(Map.of("created", created, "renamed", renamed, "failed", failed));
    }

    private PalaisSsoPlan plan(String token) {
        List<PalaisSsoPlan.Person> rows = people.findAll().stream()
                .map(p -> new PalaisSsoPlan.Person(p.getName(), p.getNameOriginal(), p.getEmail(),
                        p.getFirstName(), p.getLastName()))
                .toList();
        return PalaisSsoPlan.of(rows, keycloak.accounts(token));
    }

    static void requireOwner(Authentication caller) {
        if (!(caller instanceof JwtAuthenticationToken)
                || caller.getAuthorities().stream().noneMatch(a -> "ROLE_manage-users".equals(a.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static ResponseEntity<?> reply(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(BackendApiResponse.success(body));
    }
}
