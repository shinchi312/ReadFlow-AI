package com.humanize.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class JwtAuthFilterTest {

    private static final String TEST_SECRET = "test-jwt-secret-key-for-readflow";
    private static final String TEST_ISSUER = "humanize-auth";

    private GatewayProperties properties;
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        properties = new GatewayProperties();
        properties.getAuth().setJwtSecret(TEST_SECRET);
        properties.getAuth().setIssuer(TEST_ISSUER);
        filter = new JwtAuthFilter(properties);
    }

    @Test
    void allowsPublicPathsWithoutToken() throws Exception {
        for (String path : new String[]{"/api/auth/google/id-token", "/api/gateway/routes", "/internal/service/ping", "/actuator/health"}) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse res = new MockHttpServletResponse();
            AtomicBoolean passed = new AtomicBoolean(false);
            FilterChain chain = (r, s) -> passed.set(true);

            filter.doFilter(req, res, chain);

            assertTrue(passed.get(), "Expected public path to pass: " + path);
            assertEquals(200, res.getStatus());
        }
    }

    @Test
    void rejectsProtectedApiWithoutAuthorizationHeader() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/library/books/user/u1");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(req, res, (r, s) -> passed.set(true));

        assertEquals(401, res.getStatus());
        assertTrue(!passed.get());
    }

    @Test
    void rejectsRefreshTokenOnProtectedEndpoint() throws Exception {
        String refreshToken = createToken("user-123", "u@example.com", "refresh", Instant.now().plusSeconds(300), TEST_SECRET);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/library/books/user/user-123");
        req.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken);
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, (r, s) -> {
        });

        assertEquals(401, res.getStatus());
    }

    @Test
    void rejectsExpiredOrTamperedToken() throws Exception {
        String expired = createToken("user-123", "u@example.com", "access", Instant.now().minusSeconds(10), TEST_SECRET);
        MockHttpServletRequest expiredReq = new MockHttpServletRequest("GET", "/api/reader/progress/user/user-123");
        expiredReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + expired);
        MockHttpServletResponse expiredRes = new MockHttpServletResponse();
        filter.doFilter(expiredReq, expiredRes, (r, s) -> {
        });
        assertEquals(401, expiredRes.getStatus());

        String wrongSecret = createToken("user-123", "u@example.com", "access", Instant.now().plusSeconds(300), "wrong-secret");
        MockHttpServletRequest tamperedReq = new MockHttpServletRequest("GET", "/api/reader/progress/user/user-123");
        tamperedReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + wrongSecret);
        MockHttpServletResponse tamperedRes = new MockHttpServletResponse();
        filter.doFilter(tamperedReq, tamperedRes, (r, s) -> {
        });
        assertEquals(401, tamperedRes.getStatus());
    }

    @Test
    void forwardsVerifiedUserIdAndOverridesSpoofedHeader() throws Exception {
        String accessToken = createToken("user-real-42", "sid@example.com", "access", Instant.now().plusSeconds(300), TEST_SECRET);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/library/books/user/user-real-42");
        req.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        req.addHeader(JwtAuthFilter.USER_ID_HEADER, "spoofed-attacker-id");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();
        filter.doFilter(req, res, (r, s) -> forwarded.set((HttpServletRequest) r));

        assertNotNull(forwarded.get());
        assertEquals("user-real-42", forwarded.get().getHeader(JwtAuthFilter.USER_ID_HEADER));
        assertEquals("sid@example.com", forwarded.get().getHeader(JwtAuthFilter.USER_EMAIL_HEADER));
    }

    @Test
    void resolvesDownstreamServiceRoutesCorrectly() {
        GatewayProxyController proxy = new GatewayProxyController(properties);

        assertEquals(
                URI.create("http://localhost:8082/api/library/books/user/u1?limit=10"),
                proxy.resolveTargetUri("/api/library/books/user/u1", "limit=10")
        );
        assertEquals(
                URI.create("http://localhost:8086/api/recommendations/u1"),
                proxy.resolveTargetUri("/api/recommendations/u1", null)
        );
        assertEquals(
                URI.create("http://localhost:8087/api/notifications/preferences/u1"),
                proxy.resolveTargetUri("/api/notifications/preferences/u1", null)
        );
        assertEquals(
                URI.create("http://localhost:8088/api/ai/summary/u1/b1"),
                proxy.resolveTargetUri("/api/ai/summary/u1/b1", null)
        );
        assertNull(proxy.resolveTargetUri("/api/unknown/test", null));
    }

    private String createToken(String userId, String email, String tokenUse, Instant expiresAt, String secret) {
        return JWT.create()
                .withIssuer(TEST_ISSUER)
                .withSubject(userId)
                .withClaim("email", email)
                .withClaim("token_use", tokenUse)
                .withIssuedAt(Date.from(Instant.now().minusSeconds(30)))
                .withExpiresAt(Date.from(expiresAt))
                .sign(Algorithm.HMAC256(secret));
    }
}
