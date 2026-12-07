package tw.com.tymbackend.module.palais;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class PalaisSsoControllerTest {
    private static final Jwt JWT = Jwt.withTokenValue("t").header("alg", "none").subject("u").build();

    @Test
    void onlyAnOwnerWithARealTokenMayCreateAccounts() {
        var owner = List.of(new SimpleGrantedAuthority("ROLE_manage-users"));
        assertDoesNotThrow(() -> PalaisSsoController.requireOwner(new JwtAuthenticationToken(JWT, owner)));
        assertThrows(ResponseStatusException.class,
                () -> PalaisSsoController.requireOwner(new JwtAuthenticationToken(JWT, List.of())));
        // the internal machine token carries the role but is not a person
        assertThrows(ResponseStatusException.class, () -> PalaisSsoController.requireOwner(
                new UsernamePasswordAuthenticationToken("internal", null, owner)));
        assertThrows(ResponseStatusException.class, () -> PalaisSsoController.requireOwner(null));
    }
}
