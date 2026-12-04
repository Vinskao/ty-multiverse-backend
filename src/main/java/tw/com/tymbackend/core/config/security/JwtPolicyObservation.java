package tw.com.tymbackend.core.config.security;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Evaluates candidate rules after the existing decoder accepts the token.
 *
 * Each difference is emitted with the issuing client (azp) and the route, so the logs answer which client calling which
 * route would be rejected once the candidate rules are enforced. Tokens, queries and identifiers are never emitted.
 */
record JwtPolicyObservation(String issuer, String audience, Consumer<Event> sink) {
    record Event(String reason, String azp, String route) {}

    private static final Pattern SAFE_CLIENT = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern IDENTIFIER_SEGMENT = Pattern.compile("[0-9]+|[0-9a-fA-F-]{32,36}");

    Jwt observe(Jwt jwt) {
        return observe(jwt, "unknown");
    }

    Jwt observe(Jwt jwt, String route) {
        Map<String, Object> claims = jwt.getClaims();
        String azp = safeClient(claims.get("azp"));
        if (!issuer.equals(claims.get("iss"))) {
            sink.accept(new Event("issuer_mismatch", azp, route));
        }
        Object audiences = claims.get("aud");
        // Same rule as Maya: the audience lists the client, or the token was issued to that client (azp).
        if (!audience.equals(audiences)
                && !(audiences instanceof Collection<?> values && values.contains(audience))
                && !audience.equals(claims.get("azp"))) {
            sink.accept(new Event("audience_mismatch", azp, route));
        }
        if (claims.get("resource_access") instanceof Map<?, ?> clients
                && clients.values().stream().anyMatch(JwtPolicyObservation::hasAdminRole)
                && !hasAdminRole(clients.get(audience))
                && !hasAdminRole(claims.get("realm_access"))) {
            sink.accept(new Event("admin_role_source_mismatch", azp, route));
        }
        return jwt;
    }

    /** "GET /a/:id/b": method plus path; no query, and segments that look like ids, emails or are very long become :id. */
    static String route(String method, String path) {
        if (method == null || path == null || path.isBlank()) {
            return "unknown";
        }
        String clean = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        StringBuilder out = new StringBuilder(method.toUpperCase(Locale.ROOT)).append(' ');
        for (String segment : clean.split("/", -1)) {
            if (segment.isEmpty()) {
                continue;
            }
            boolean identifier = segment.length() > 40 || segment.contains("@") || segment.contains("%")
                    || IDENTIFIER_SEGMENT.matcher(segment).matches() || !segment.matches("[A-Za-z0-9._~-]+");
            out.append('/').append(identifier ? ":id" : segment);
        }
        return out.length() == method.length() + 1 ? out.append('/').toString() : out.toString();
    }

    static String safeClient(Object azp) {
        if (azp == null) {
            return "none";
        }
        String value = azp.toString();
        return SAFE_CLIENT.matcher(value).matches() ? value : "invalid";
    }

    private static boolean hasAdminRole(Object access) {
        return access instanceof Map<?, ?> map
                && map.get("roles") instanceof Collection<?> roles
                && roles.contains("manage-users");
    }
}
