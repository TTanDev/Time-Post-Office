package com.unseenletter.controller;

import com.unseenletter.service.AuditQueueService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Lightweight, unauthenticated probe for CDN/systemd/monitoring checks. */
@RestController
public class HealthController {
    private final AuditQueueService auditQueueService;

    public HealthController(AuditQueueService auditQueueService) {
        this.auditQueueService = auditQueueService;
    }

    @GetMapping({"/healthz", "/api/healthz"})
    public ResponseEntity<Map<String, Object>> health() {
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        double usedPercent = max <= 0 ? 0 : used * 100.0 / max;
        boolean healthy = auditQueueService.isRunning() && usedPercent < 95.0;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", healthy ? "UP" : "DEGRADED");
        body.put("heapUsedMb", used / 1024 / 1024);
        body.put("heapMaxMb", max / 1024 / 1024);
        body.put("heapUsedPercent", Math.round(usedPercent * 100.0) / 100.0);
        body.put("auditQueueSize", auditQueueService.getQueueSize());
        return ResponseEntity.status(healthy ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}
