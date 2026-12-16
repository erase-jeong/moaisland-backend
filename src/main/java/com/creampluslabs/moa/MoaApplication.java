package com.creampluslabs.moa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@SpringBootApplication
@RestController
public class MoaApplication {
    private final JdbcClient db;

    public MoaApplication(JdbcClient db) {
        this.db = db;
    }

    public static void main(String[] args) {
        SpringApplication.run(MoaApplication.class, args);
    }

    @GetMapping("/api/health")
    public Map<String, String> health() {
        db.sql("SELECT 1 FROM families LIMIT 0").query(Integer.class).list();
        return Map.of("status", "UP");
    }
}
