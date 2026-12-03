package io.manulattice.http;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReadinessController {
    private static final String REQUIRED_SCHEMA = "1";
    private final JdbcTemplate jdbc;

    ReadinessController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/internal/ready")
    ResponseEntity<Map<String, String>> ready() {
        try {
            var ready = jdbc.queryForObject("""
                    SELECT COALESCE((SELECT version FROM flyway_schema_history WHERE version IS NOT NULL
                                     ORDER BY installed_rank DESC LIMIT 1) = ?, false)
                           AND NOT EXISTS (SELECT FROM flyway_schema_history WHERE NOT success)
                    """, Boolean.class, REQUIRED_SCHEMA);
            if (Boolean.TRUE.equals(ready)) {
                return ResponseEntity.ok(Map.of("status", "UP"));
            }
        } catch (DataAccessException error) {
            return unavailable();
        }
        return unavailable();
    }

    private static ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
    }
}
