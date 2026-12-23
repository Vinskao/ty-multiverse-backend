package tw.com.tymbackend.module.health;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Whether the signed-in account is the founder, whose phone uploads with the ingest token. Both then work on the same records:
 * the founder never gets a second, separate set. HEALTH_OWNER_SUBJECT (Keycloak user id) narrows it to one account when set.
 */
@Component
class FounderIdentity {
    private final String subject;

    FounderIdentity(@Value("${health-data.owner-subject:${HEALTH_OWNER_SUBJECT:}}") String subject) {
        this.subject = subject.trim();
    }

    boolean matches(Authentication user) {
        return user != null && user.getAuthorities().stream().anyMatch(a -> "ROLE_manage-users".equals(a.getAuthority()))
                && (subject.isEmpty() || subject.equals(user.getName()));
    }
}
