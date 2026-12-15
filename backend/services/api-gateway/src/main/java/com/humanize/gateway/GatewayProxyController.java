package com.humanize.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.Enumeration;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StreamUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

@RestController
public class GatewayProxyController {

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailers",
            "transfer-encoding",
            "upgrade",
            "host",
            "content-length"
    );

    private static final Map<String, String> PREFIX_TO_ROUTE_KEY = Map.of(
            "auth", "auth",
            "library", "library",
            "ingestion", "ingestion",
            "reader", "reader",
            "activity", "activity",
            "recommendation", "recommendation",
            "recommendations", "recommendation",
            "notification", "notification",
            "notifications", "notification",
            "ai", "ai"
    );

    private final GatewayProperties properties;
    private final RestClient restClient;

    public GatewayProxyController(GatewayProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.create();
    }

    @RequestMapping({
            "/api/auth/**",
            "/api/library/**",
            "/api/ingestion/**",
            "/api/reader/**",
            "/api/activity/**",
            "/api/recommendation/**",
            "/api/recommendations/**",
            "/api/notification/**",
            "/api/notifications/**",
            "/api/ai/**"
    })
    public ResponseEntity<byte[]> proxy(HttpServletRequest request) throws IOException {
        URI targetUri = resolveTargetUri(request.getRequestURI(), request.getQueryString());
        if (targetUri == null) {
            return ResponseEntity.notFound().build();
        }

        HttpMethod method = HttpMethod.valueOf(request.getMethod());
        byte[] body = StreamUtils.copyToByteArray(request.getInputStream());

        RestClient.RequestBodySpec spec = restClient.method(method)
                .uri(targetUri)
                .headers(headers -> copyRequestHeaders(request, headers));

        if (body.length > 0 && method != HttpMethod.GET && method != HttpMethod.HEAD) {
            spec.body(body);
        }

        return spec.exchange((clientReq, clientRes) -> {
            HttpHeaders responseHeaders = new HttpHeaders();
            clientRes.getHeaders().forEach((name, values) -> {
                if (!HOP_BY_HOP_HEADERS.contains(name.toLowerCase())) {
                    responseHeaders.put(name, values);
                }
            });
            byte[] responseBody = StreamUtils.copyToByteArray(clientRes.getBody());
            return ResponseEntity.status(clientRes.getStatusCode())
                    .headers(responseHeaders)
                    .body(responseBody);
        });
    }

    URI resolveTargetUri(String requestPath, String queryString) {
        if (!StringUtils.hasText(requestPath) || !requestPath.startsWith("/api/")) {
            return null;
        }
        String remainder = requestPath.substring("/api/".length());
        int slashIdx = remainder.indexOf('/');
        String prefix = slashIdx >= 0 ? remainder.substring(0, slashIdx) : remainder;
        String routeKey = PREFIX_TO_ROUTE_KEY.get(prefix);
        if (routeKey == null) {
            return null;
        }
        String baseUrl = properties.getGateway().getRoutes().get(routeKey);
        if (!StringUtils.hasText(baseUrl)) {
            return null;
        }
        String normalizedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String fullUrl = normalizedBase + requestPath + (StringUtils.hasText(queryString) ? "?" + queryString : "");
        return URI.create(fullUrl);
    }

    private void copyRequestHeaders(HttpServletRequest request, HttpHeaders target) {
        Enumeration<String> headerNames = request.getHeaderNames();
        if (headerNames == null) {
            return;
        }
        while (headerNames.hasMoreElements()) {
            String name = headerNames.nextElement();
            if (HOP_BY_HOP_HEADERS.contains(name.toLowerCase())) {
                continue;
            }
            Enumeration<String> values = request.getHeaders(name);
            while (values != null && values.hasMoreElements()) {
                target.add(name, values.nextElement());
            }
        }
    }
}
