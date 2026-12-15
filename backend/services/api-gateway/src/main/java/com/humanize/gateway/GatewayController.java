package com.humanize.gateway;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/gateway")
public class GatewayController {

    private final GatewayProperties properties;

    public GatewayController(GatewayProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/routes")
    public Map<String, String> routes() {
        return Map.copyOf(properties.getGateway().getRoutes());
    }
}
