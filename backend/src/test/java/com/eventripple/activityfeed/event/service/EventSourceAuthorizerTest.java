package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.event.dto.EventRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventSourceAuthorizerTest {

    private final EventSourceAuthorizer authorizer = new EventSourceAuthorizer();

    @Test
    void allowsAdminForAnySourceAndMatchingServiceToken() {
        EventRequest req = new EventRequest(null, "billing", "invoice.created",
                "2026-12-27T12:00:00Z", "Asha", "u-1", "INV-1", null);
        Jwt adminJwt = jwt("admin");
        Jwt billingJwt = jwt("billing");

        assertThatCode(() -> authorizer.verifyCanPublish(req, null)).doesNotThrowAnyException();
        assertThatCode(() -> authorizer.verifyCanPublish(req,
                new JwtAuthenticationToken(adminJwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")))))
                .doesNotThrowAnyException();
        assertThatCode(() -> authorizer.verifyCanPublish(req,
                new JwtAuthenticationToken(billingJwt, List.of(new SimpleGrantedAuthority("ROLE_SERVICE")))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsServiceTokenForDifferentSource() {
        EventRequest req = new EventRequest(null, "crm", "deal.won",
                "2026-12-27T12:00:00Z", "Rohan", "u-2", "DEAL-1", null);
        Jwt billingJwt = jwt("billing");

        assertThatThrownBy(() -> authorizer.verifyCanPublish(req,
                new JwtAuthenticationToken(billingJwt, List.of(new SimpleGrantedAuthority("ROLE_SERVICE")))))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Service token subject does not match event source");
    }

    private Jwt jwt(String subject) {
        return Jwt.withTokenValue("tok")
                .header("alg", "HS256")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }
}
