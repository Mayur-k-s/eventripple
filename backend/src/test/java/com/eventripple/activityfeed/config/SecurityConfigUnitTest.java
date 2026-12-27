package com.eventripple.activityfeed.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityConfigUnitTest {

    private final SecurityConfig config = new SecurityConfig();

    @Test
    void validatesJwtSecretPresenceAndLength() {
        SecurityProperties props = new SecurityProperties();
        assertThatThrownBy(() -> config.jwtDecoder(props)).isInstanceOf(IllegalStateException.class);
        props.setJwtSecret("   ");
        assertThatThrownBy(() -> config.jwtDecoder(props)).isInstanceOf(IllegalStateException.class);
        props.setJwtSecret("too-short");
        assertThatThrownBy(() -> config.jwtDecoder(props)).isInstanceOf(IllegalStateException.class);
        props.setJwtSecret("this-is-a-valid-secret-at-least-32-bytes-long!");
        assertThat(config.jwtDecoder(props)).isNotNull();
    }

    @Test
    void extractsRolesFromListAndSingleClaimIgnoringNullAndBlank() {
        JwtAuthenticationConverter converter = config.jwtAuthenticationConverter();
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .claim("roles", Arrays.asList("admin", "ROLE_SERVICE", null, "   "))
                .claim("role", "user")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertThat(converter.convert(jwt).getAuthorities())
                .extracting("authority")
                .contains("ROLE_ADMIN", "ROLE_SERVICE", "ROLE_USER");

        Jwt emptyRoles = Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .claim("roles", List.of())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        assertThat(converter.convert(emptyRoles).getAuthorities())
                .extracting("authority")
                .doesNotContain("ROLE_ADMIN", "ROLE_SERVICE", "ROLE_USER");
    }
}
