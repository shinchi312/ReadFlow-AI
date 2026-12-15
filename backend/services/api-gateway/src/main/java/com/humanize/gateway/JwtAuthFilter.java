package com.humanize.gateway;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String USER_ID_HEADER = "X-User-Id";
    public static final String USER_EMAIL_HEADER = "X-User-Email";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String TOKEN_USE_CLAIM = "token_use";
    private static final String TOKEN_USE_ACCESS = "access";

    private final GatewayProperties properties;

    public JwtAuthFilter(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return path == null
                || !path.startsWith("/api/")
                || path.startsWith("/api/auth/")
                || path.equals("/api/gateway/routes")
                || path.startsWith("/internal/")
                || path.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            writeUnauthorized(response, "Missing or malformed Authorization header");
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (!StringUtils.hasText(token)) {
            writeUnauthorized(response, "Empty bearer token");
            return;
        }

        DecodedJWT decoded;
        try {
            decoded = verifier().verify(token);
        } catch (JWTVerificationException | IllegalStateException ex) {
            writeUnauthorized(response, "Invalid or expired access token");
            return;
        }

        String userId = decoded.getSubject();
        if (!StringUtils.hasText(userId)) {
            writeUnauthorized(response, "Token subject is missing");
            return;
        }

        String email = decoded.getClaim("email").asString();
        HttpServletRequest authenticatedRequest = new AuthenticatedHeaderRequestWrapper(request, userId, email);
        filterChain.doFilter(authenticatedRequest, response);
    }

    private JWTVerifier verifier() {
        String secret = properties.getAuth().getJwtSecret();
        if (!StringUtils.hasText(secret)) {
            throw new IllegalStateException("AUTH_JWT_SECRET is not configured");
        }
        return JWT.require(Algorithm.HMAC256(secret))
                .withIssuer(properties.getAuth().getIssuer())
                .withClaim(TOKEN_USE_CLAIM, TOKEN_USE_ACCESS)
                .build();
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"error\":\"unauthorized\",\"message\":\"" + message + "\"}");
    }

    private static final class AuthenticatedHeaderRequestWrapper extends HttpServletRequestWrapper {
        private final Map<String, String> injectedHeaders = new LinkedHashMap<>();

        private AuthenticatedHeaderRequestWrapper(HttpServletRequest request, String userId, String email) {
            super(request);
            injectedHeaders.put(USER_ID_HEADER.toLowerCase(Locale.ROOT), userId);
            if (StringUtils.hasText(email)) {
                injectedHeaders.put(USER_EMAIL_HEADER.toLowerCase(Locale.ROOT), email);
            }
        }

        @Override
        public String getHeader(String name) {
            if (name == null) {
                return null;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (USER_ID_HEADER.toLowerCase(Locale.ROOT).equals(lower)
                    || USER_EMAIL_HEADER.toLowerCase(Locale.ROOT).equals(lower)) {
                return injectedHeaders.get(lower);
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (name != null) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (USER_ID_HEADER.toLowerCase(Locale.ROOT).equals(lower)
                        || USER_EMAIL_HEADER.toLowerCase(Locale.ROOT).equals(lower)) {
                    String value = injectedHeaders.get(lower);
                    return value == null
                            ? Collections.emptyEnumeration()
                            : Collections.enumeration(List.of(value));
                }
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Map<String, String> names = new LinkedHashMap<>();
            Enumeration<String> existing = super.getHeaderNames();
            if (existing != null) {
                while (existing.hasMoreElements()) {
                    String headerName = existing.nextElement();
                    names.put(headerName.toLowerCase(Locale.ROOT), headerName);
                }
            }
            names.put(USER_ID_HEADER.toLowerCase(Locale.ROOT), USER_ID_HEADER);
            if (injectedHeaders.containsKey(USER_EMAIL_HEADER.toLowerCase(Locale.ROOT))) {
                names.put(USER_EMAIL_HEADER.toLowerCase(Locale.ROOT), USER_EMAIL_HEADER);
            } else {
                names.remove(USER_EMAIL_HEADER.toLowerCase(Locale.ROOT));
            }
            return Collections.enumeration(names.values());
        }
    }
}
