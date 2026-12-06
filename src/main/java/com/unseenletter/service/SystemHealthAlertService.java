package com.unseenletter.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Periodically checks process pressure and sends one throttled alert per incident. */
@Service
public class SystemHealthAlertService {
    private static final Logger logger = LoggerFactory.getLogger(SystemHealthAlertService.class);
    private final MailService mailService;
    private final AuditQueueService auditQueueService;

    @Value("${monitoring.enabled:true}")
    private boolean enabled;
    @Value("${monitoring.alert-email:${admin.alert-email}}")
    private String alertEmail;
    @Value("${monitoring.memory-threshold-percent:85}")
    private int memoryThresholdPercent;
    @Value("${monitoring.queue-threshold:200}")
    private int queueThreshold;
    @Value("${monitoring.alert-cooldown-ms:21600000}")
    private long alertCooldownMs;

    private final AtomicBoolean alertActive = new AtomicBoolean(false);
    private volatile long lastAlertAt;

    public SystemHealthAlertService(MailService mailService, AuditQueueService auditQueueService) {
        this.mailService = mailService;
        this.auditQueueService = auditQueueService;
    }

    @PostConstruct
    public void init() {
        logger.info("System health monitoring enabled={}, memoryThreshold={}%, queueThreshold={}",
                enabled, memoryThresholdPercent, queueThreshold);
    }

    @Scheduled(fixedDelayString = "${monitoring.check-interval-ms:300000}")
    public void check() {
        if (!enabled || alertEmail == null || alertEmail.isBlank()) {
            return;
        }
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        int usedPercent = max <= 0 ? 0 : (int) Math.round(used * 100.0 / max);
        int queueSize = auditQueueService.getQueueSize();
        boolean pressured = usedPercent >= memoryThresholdPercent || queueSize >= queueThreshold;
        long now = System.currentTimeMillis();

        if (!pressured) {
            alertActive.set(false);
            return;
        }
        // 严格遵守冷却时间，避免指标在阈值上下抖动时反复重置 alertActive 造成邮件轰炸
        if (lastAlertAt > 0 && now - lastAlertAt < alertCooldownMs) {
            return;
        }
        if (!alertActive.compareAndSet(false, true) && now - lastAlertAt < alertCooldownMs) {
            return;
        }

        Map<String, String> params = new HashMap<>();
        params.put("alertType", usedPercent >= memoryThresholdPercent ? "JVM 堆内存使用率过高" : "审核队列积压");
        params.put("memoryUsage", String.valueOf(usedPercent));
        params.put("heapUsed", String.valueOf(used / 1024 / 1024));
        params.put("heapMax", String.valueOf(max / 1024 / 1024));
        params.put("queueSize", String.valueOf(queueSize));
        params.put("detectedAt", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        params.put("uptime", formatDuration(ManagementRuntime.uptime()));
        params.put("recommendation", "请检查 /healthz、GC 日志和服务器内存；确认 swap 已启用，必要时降低 JAVA_XMX 或扩容。");
        try {
            mailService.sendMail(alertEmail, "resource_alert", params);
            lastAlertAt = now;
            logger.warn("Resource pressure alert sent: heap={}%, queue={}", usedPercent, queueSize);
        } catch (Exception e) {
            // 告警失败不能影响主业务线程，下一轮冷却后重试。
            alertActive.set(false);
            logger.error("Failed to send resource pressure alert", e);
        }
    }

    private String formatDuration(long millis) {
        long seconds = millis / 1000;
        return (seconds / 86400) + "d " + ((seconds % 86400) / 3600) + "h "
                + ((seconds % 3600) / 60) + "m";
    }

    private static final class ManagementRuntime {
        private static long uptime() {
            return java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
        }
    }
}
