package com.sentinel.marketsim.controller;

import com.sentinel.marketsim.model.ScenarioType;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /scenarios/{type}: will inject an abuse pattern so analysts can watch an alert fire.
 *
 * <p>STUB until week 5 (it ships with the Spoofing rule). It already validates the type so the URL
 * contract is settled; a valid type returns 501 Not Implemented rather than pretending to work.
 */
@RestController
@RequestMapping("/scenarios")
public class ScenarioController {

    @PostMapping("/{type}")
    public ResponseEntity<Map<String, Object>> inject(@PathVariable String type) {
        var scenario = ScenarioType.parse(type);
        if (scenario.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Unknown scenario '" + type + "'",
                    "supported", ScenarioType.values()));
        }
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body(Map.of(
                "scenario", scenario.get(),
                "message", "Scenario injection arrives in week 5"));
    }
}
