package com.eventripple.activityfeed.event.service;

import com.eventripple.activityfeed.event.dto.EventRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class EventSourceAuthorizer {

    private static final String ROLE_ADMIN = "ROLE_ADMIN";

    public void verifyCanPublish(EventRequest request, Authentication authentication) {
        if (authentication == null || hasRole(authentication, ROLE_ADMIN)) {
            return;
        }
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (!Objects.equals(subject, request.source())) {
                throw new AccessDeniedException("Service token subject does not match event source");
            }
        }
    }

    private boolean hasRole(Authentication authentication, String role) {
        return authentication.getAuthorities().stream()
                .anyMatch(a -> role.equals(a.getAuthority()));
    }
}
