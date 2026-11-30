
package com.snapworld.snapworld_server;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class StatusController {

    // Health endpoint only.
    // The home page and /api/status are already
    // provided by ServerController.

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of(
                "application", "SNAPWORLD",
                "status", "UP",
                "message", "Backend is healthy."
        );
    }
}
