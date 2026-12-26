package com.eventripple.activityfeed;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

public final class TestJwtHelper {

    public static final String TEST_SECRET = "test-jwt-secret-that-is-at-least-32-bytes-long!";

    private TestJwtHelper() {
    }

    public static String adminToken() {
        return token("admin-user", List.of("ADMIN"), Instant.now().plusSeconds(3600), TEST_SECRET);
    }

    public static String userToken() {
        return token("viewer-user", List.of("USER"), Instant.now().plusSeconds(3600), TEST_SECRET);
    }

    public static String serviceToken(String source) {
        return token(source, List.of("SERVICE"), Instant.now().plusSeconds(3600), TEST_SECRET);
    }

    public static String expiredToken() {
        return token("admin-user", List.of("ADMIN"), Instant.now().minusSeconds(300), TEST_SECRET);
    }

    public static String wronglySignedToken() {
        return token("admin-user", List.of("ADMIN"), Instant.now().plusSeconds(3600),
                "a-completely-different-secret-at-least-32-bytes!");
    }

    public static String token(String subject, List<String> roles, Instant exp, String secret) {
        String rolesJson = roles.stream().map(r -> "\"" + r + "\"").collect(Collectors.joining(","));
        long iat = exp.minusSeconds(3600).getEpochSecond();
        String header = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = base64Url((
                "{\"sub\":\"" + subject + "\",\"roles\":[" + rolesJson + "],\"iat\":" + iat + ",\"exp\":" + exp.getEpochSecond() + "}"
        ).getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = base64Url(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
            return signingInput + "." + signature;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign test JWT", ex);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
