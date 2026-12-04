package tw.com.tymbackend.core.config.security;

import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.security.oauth2.jwt.Jwt;

/** Evaluates candidate rules after the existing decoder accepts the token. */
record JwtPolicyObservation(String issuer, String audience, Consumer<String> recordMismatch) {
    Jwt observe(Jwt jwt) {
        Map<String, Object> claims = jwt.getClaims();
        if (!issuer.equals(claims.get("iss"))) {
            recordMismatch.accept("issuer_mismatch");
        }
        Object audiences = claims.get("aud");
        if (!audience.equals(audiences)
                && !(audiences instanceof Collection<?> values && values.contains(audience))) {
            recordMismatch.accept("audience_mismatch");
        }
        if (claims.get("resource_access") instanceof Map<?, ?> clients
                && clients.values().stream().anyMatch(JwtPolicyObservation::hasAdminRole)
                && !hasAdminRole(clients.get(audience))
                && !hasAdminRole(claims.get("realm_access"))) {
            recordMismatch.accept("admin_role_source_mismatch");
        }
        return jwt;
    }

    private static boolean hasAdminRole(Object access) {
        return access instanceof Map<?, ?> map
                && map.get("roles") instanceof Collection<?> roles
                && roles.contains("manage-users");
    }
}
