package tw.com.tymbackend.core.config.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.assertj.core.api.Assertions.assertThat;

class JwtPolicyObservationTest {
    private final List<String> events = new ArrayList<>();
    private final JwtPolicyObservation observer =
            new JwtPolicyObservation("https://issuer.example/realm", "site-api", events::add);

    @Test
    void matchingTokenEmitsNothingAndReturnsTheSameJwt() {
        Jwt jwt = token("https://issuer.example/realm", "site-api", "site-api");
        assertThat(observer.observe(jwt)).isSameAs(jwt);
        assertThat(events).isEmpty();
    }

    @Test
    void mismatchesAreOnlyRecordedUsingFixedReasonCodes() {
        Jwt jwt = token("https://other.example/realm", "other-api", "unrelated-client");
        assertThat(observer.observe(jwt)).isSameAs(jwt);
        assertThat(events).containsExactly("issuer_mismatch", "audience_mismatch", "admin_role_source_mismatch");
    }

    private Jwt token(String issuer, String audience, String roleClient) {
        return Jwt.withTokenValue("synthetic-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .audience(List.of(audience))
                .claim("resource_access", Map.of(roleClient, Map.of("roles", List.of("manage-users"))))
                .build();
    }
}
