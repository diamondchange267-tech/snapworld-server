
package com.snapworld.snapworld_server;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class StatusController {

    @GetMapping("/")
    public Map<String, Object> home() {
        return Map.of(
            "application", "SNAPWORLD",
            "status", "ONLINE",
            "message", "SNAPWORLD backend is running."
        );
    }

    @GetMapping("/api/status")
    public Map<String, Object> status() {
        return Map.of(
            "application", "SNAPWORLD",
            "status", "ONLINE"
        );
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP"
        );
    }
}
