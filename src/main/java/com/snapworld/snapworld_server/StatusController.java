
package com.snapworld.snapworld_server;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class StatusController {

    // PUBLIC BACKEND HOME PAGE
    @GetMapping("/")
    public Map<String, Object> home() {
        return Map.of(
                "application", "SNAPWORLD",
                "status", "ONLINE",
                "message", "SNAPWORLD backend is running."
        );
    }

    // PUBLIC HEALTH CHECK
    // /api/status is already handled by ServerController.
    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of(
                "application", "SNAPWORLD",
                "status", "UP"
        );
    }
}
