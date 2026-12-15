package com.humanize.gateway;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app")
public class GatewayProperties {

    private Auth auth = new Auth();
    private Gateway gateway = new Gateway();

    public Auth getAuth() {
        return auth;
    }

    public void setAuth(Auth auth) {
        this.auth = auth;
    }

    public Gateway getGateway() {
        return gateway;
    }

    public void setGateway(Gateway gateway) {
        this.gateway = gateway;
    }

    public static class Auth {
        private String jwtSecret = "dev-secret-change-me";
        private String issuer = "humanize-auth";

        public String getJwtSecret() {
            return jwtSecret;
        }

        public void setJwtSecret(String jwtSecret) {
            this.jwtSecret = jwtSecret;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }
    }

    public static class Gateway {
        private Map<String, String> routes = new LinkedHashMap<>(Map.of(
                "auth", "http://localhost:8081",
                "library", "http://localhost:8082",
                "ingestion", "http://localhost:8083",
                "reader", "http://localhost:8084",
                "activity", "http://localhost:8085",
                "recommendation", "http://localhost:8086",
                "notification", "http://localhost:8087",
                "ai", "http://localhost:8088"
        ));

        public Map<String, String> getRoutes() {
            return routes;
        }

        public void setRoutes(Map<String, String> routes) {
            this.routes = routes;
        }
    }
}
