package com.eventripple.activityfeed.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "eventripple.security")
public class SecurityProperties {

    private String jwtSecret;
    private List<String> corsAllowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));
    private long jwtTtlSeconds = 3600L;
    private int authMaxFailuresPerWindow = 5;
    private int authWindowSeconds = 60;
    private String bootstrapAdminEmail = "";
    private String bootstrapAdminName = "Admin";
    private String bootstrapAdminPassword = "";

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public List<String> getCorsAllowedOrigins() {
        return corsAllowedOrigins;
    }

    public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) {
        this.corsAllowedOrigins = corsAllowedOrigins == null ? List.of() : corsAllowedOrigins;
    }

    public long getJwtTtlSeconds() {
        return jwtTtlSeconds;
    }

    public void setJwtTtlSeconds(long jwtTtlSeconds) {
        this.jwtTtlSeconds = jwtTtlSeconds;
    }

    public int getAuthMaxFailuresPerWindow() {
        return authMaxFailuresPerWindow;
    }

    public void setAuthMaxFailuresPerWindow(int authMaxFailuresPerWindow) {
        this.authMaxFailuresPerWindow = authMaxFailuresPerWindow;
    }

    public int getAuthWindowSeconds() {
        return authWindowSeconds;
    }

    public void setAuthWindowSeconds(int authWindowSeconds) {
        this.authWindowSeconds = authWindowSeconds;
    }

    public String getBootstrapAdminEmail() {
        return bootstrapAdminEmail;
    }

    public void setBootstrapAdminEmail(String bootstrapAdminEmail) {
        this.bootstrapAdminEmail = bootstrapAdminEmail == null ? "" : bootstrapAdminEmail;
    }

    public String getBootstrapAdminName() {
        return bootstrapAdminName;
    }

    public void setBootstrapAdminName(String bootstrapAdminName) {
        this.bootstrapAdminName = (bootstrapAdminName == null || bootstrapAdminName.isBlank())
                ? "Admin"
                : bootstrapAdminName;
    }

    public String getBootstrapAdminPassword() {
        return bootstrapAdminPassword;
    }

    public void setBootstrapAdminPassword(String bootstrapAdminPassword) {
        this.bootstrapAdminPassword = bootstrapAdminPassword == null ? "" : bootstrapAdminPassword;
    }
}
