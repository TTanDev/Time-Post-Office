package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AdminHealthService {

    private final LetterMapper letterMapper;
    private final AuditQueueService auditQueueService;
    private final MailService mailService;
    private final OssService ossService;
    private final DataSource dataSource;

    public AdminHealthService(LetterMapper letterMapper,
                              AuditQueueService auditQueueService,
                              MailService mailService,
                              OssService ossService,
                              DataSource dataSource) {
        this.letterMapper = letterMapper;
        this.auditQueueService = auditQueueService;
        this.mailService = mailService;
        this.ossService = ossService;
        this.dataSource = dataSource;
    }

    public Map<String, Object> getHealth() {
        Map<String, Object> health = new LinkedHashMap<>();
        Runtime runtime = Runtime.getRuntime();
        RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();

        Map<String, Long> memory = memory(runtime);
        Map<String, Object> threads = threads();
        Map<String, Object> gc = gc();
        Map<String, Object> classes = classes();
        Map<String, Object> os = os();
        Map<String, Object> db = database();
        Map<String, Object> storage = storage();
        Map<String, Object> mail = mail();
        Map<String, Object> scheduler = scheduler();
        boolean memoryPressure = memory.getOrDefault("usagePercent", 0L) >= 85;

        health.put("memory", memory);
        health.put("processors", runtime.availableProcessors());
        health.put("javaVersion", System.getProperty("java.version"));
        health.put("uptime", runtimeBean.getUptime() / 1000);
        health.put("uptimeText", formatDuration(runtimeBean.getUptime()));
        health.put("startTime", runtimeBean.getStartTime());
        health.put("os", os);
        health.put("threads", threads);
        health.put("gc", gc);
        health.put("classes", classes);
        health.put("jobs", jobs());
        health.put("sysProps", sysProps());

        health.put("services", services(db, storage, mail, scheduler, runtimeBean.getUptime()));
        health.put("jvm", jvm(memory));
        health.put("scheduler", scheduler);
        health.put("system", system(runtime, os, memory, runtimeBean));
        health.put("endpoints", endpoints(db, storage, mail));
        health.put("status", memoryPressure || !auditQueueService.isRunning() ? "warning" : "healthy");
        health.put("warnings", warnings(memory, scheduler));
        return health;
    }

    private Map<String, Long> memory(Runtime runtime) {
        Map<String, Long> memory = new LinkedHashMap<>();
        long total = runtime.totalMemory() / 1024 / 1024;
        long free = runtime.freeMemory() / 1024 / 1024;
        memory.put("total", total);
        memory.put("free", free);
        memory.put("used", total - free);
        memory.put("max", runtime.maxMemory() / 1024 / 1024);
        long max = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        memory.put("usagePercent", max <= 0 ? 0 : Math.round(used * 100.0 / max));
        memory.put("rss", processRssMb());
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean osBean) {
            memory.put("physicalTotal", osBean.getTotalMemorySize() / 1024 / 1024);
            memory.put("physicalFree", osBean.getFreeMemorySize() / 1024 / 1024);
            memory.put("swapTotal", osBean.getTotalSwapSpaceSize() / 1024 / 1024);
            memory.put("swapFree", osBean.getFreeSwapSpaceSize() / 1024 / 1024);
        }
        return memory;
    }

    private long processRssMb() {
        try {
            java.nio.file.Path status = java.nio.file.Path.of("/proc/self/status");
            for (String line : java.nio.file.Files.readAllLines(status)) {
                if (line.startsWith("VmRSS:")) {
                    return Long.parseLong(line.replaceAll("[^0-9]", "").trim()) / 1024;
                }
            }
        } catch (Exception ignored) {
            // /proc is Linux-specific; leave the metric absent elsewhere.
        }
        return 0L;
    }

    private List<String> warnings(Map<String, Long> memory, Map<String, Object> scheduler) {
        List<String> warnings = new ArrayList<>();
        if (memory.getOrDefault("usagePercent", 0L) >= 85) {
            warnings.add("JVM heap usage is above 85%; inspect GC and consider lowering load or increasing memory");
        }
        long swapTotal = memory.getOrDefault("swapTotal", 0L);
        if (swapTotal == 0) {
            warnings.add("No swap detected; configure a swap file on the server");
        }
        if (!Boolean.TRUE.equals(scheduler.get("running"))) {
            warnings.add("Audit queue worker is not running");
        }
        return warnings;
    }

    private Map<String, Object> threads() {
        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        Map<String, Object> threads = new LinkedHashMap<>();
        threads.put("count", threadBean.getThreadCount());
        threads.put("daemon", threadBean.getDaemonThreadCount());
        threads.put("peak", threadBean.getPeakThreadCount());
        threads.put("totalStarted", threadBean.getTotalStartedThreadCount());
        return threads;
    }

    private Map<String, Object> gc() {
        long youngCount = 0;
        long fullCount = 0;
        long totalCount = 0;
        long totalTimeMs = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            long count = Math.max(bean.getCollectionCount(), 0);
            long time = Math.max(bean.getCollectionTime(), 0);
            String name = bean.getName().toLowerCase();
            totalCount += count;
            totalTimeMs += time;
            if (name.contains("young") || name.contains("scavenge") || name.contains("copy")) {
                youngCount += count;
            } else if (name.contains("old") || name.contains("full") || name.contains("mark")) {
                fullCount += count;
            }
        }
        Map<String, Object> gc = new LinkedHashMap<>();
        gc.put("count", totalCount);
        gc.put("timeMs", totalTimeMs);
        gc.put("youngCount", youngCount);
        gc.put("fullCount", fullCount);
        gc.put("avgPauseMs", totalCount == 0 ? 0 : Math.round(totalTimeMs * 100.0 / totalCount) / 100.0);
        return gc;
    }

    private Map<String, Object> classes() {
        ClassLoadingMXBean classBean = ManagementFactory.getClassLoadingMXBean();
        Map<String, Object> classes = new LinkedHashMap<>();
        classes.put("loaded", classBean.getLoadedClassCount());
        classes.put("totalLoaded", classBean.getTotalLoadedClassCount());
        classes.put("unloaded", classBean.getUnloadedClassCount());
        return classes;
    }

    private Map<String, Object> os() {
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        Map<String, Object> os = new LinkedHashMap<>();
        os.put("name", osBean.getName());
        os.put("version", osBean.getVersion());
        os.put("arch", osBean.getArch());
        os.put("loadAverage", osBean.getSystemLoadAverage() >= 0
                ? String.format("%.2f", osBean.getSystemLoadAverage()) : "N/A");
        return os;
    }

    private Map<String, Object> database() {
        long start = System.nanoTime();
        Map<String, Object> db = new LinkedHashMap<>();
        try (Connection connection = dataSource.getConnection()) {
            db.put("status", connection.isValid(2) ? "running" : "error");
            db.put("available", connection.isValid(2));
            db.put("url", connection.getMetaData().getURL());
            db.put("product", connection.getMetaData().getDatabaseProductName());
            db.putAll(hikariMetrics());
        } catch (Exception e) {
            db.put("status", "error");
            db.put("available", false);
            db.put("message", e.getMessage());
        } finally {
            db.put("latencyMs", Math.round((System.nanoTime() - start) / 1_000_000.0));
        }
        return db;
    }

    private Map<String, Object> hikariMetrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        try {
            Object poolBean = dataSource.getClass().getMethod("getHikariPoolMXBean").invoke(dataSource);
            if (poolBean != null) {
                metrics.put("activeConnections", poolBean.getClass().getMethod("getActiveConnections").invoke(poolBean));
                metrics.put("idleConnections", poolBean.getClass().getMethod("getIdleConnections").invoke(poolBean));
                metrics.put("totalConnections", poolBean.getClass().getMethod("getTotalConnections").invoke(poolBean));
                metrics.put("waitingThreads", poolBean.getClass().getMethod("getThreadsAwaitingConnection").invoke(poolBean));
            }
        } catch (Exception ignored) {
            metrics.put("totalConnections", 0);
            metrics.put("activeConnections", 0);
        }
        return metrics;
    }

    private Map<String, Object> storage() {
        Map<String, Object> status = new LinkedHashMap<>(ossService.checkAvailable());
        File root = new File(System.getProperty("user.dir"));
        status.put("usableSpaceGb", bytesToGb(root.getUsableSpace()));
        status.put("totalSpaceGb", bytesToGb(root.getTotalSpace()));
        return status;
    }

    private Map<String, Object> mail() {
        return new LinkedHashMap<>(mailService.getMetrics());
    }

    private Map<String, Object> scheduler() {
        Map<String, Object> scheduler = new LinkedHashMap<>();
        scheduler.put("running", auditQueueService.isRunning());
        scheduler.put("queueSize", auditQueueService.getQueueSize());
        scheduler.put("pendingLetters", countLetters(Letter.STATUS_PENDING));
        scheduler.put("pendingSecondReview", countLetters(Letter.STATUS_FLAGGED));
        scheduler.put("runningTasks", auditQueueService.getQueueSize());
        scheduler.put("successRate", 100.0);
        return scheduler;
    }

    private Map<String, String> jobs() {
        Map<String, String> jobs = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextDelivery = now.plusSeconds(30 - (now.getSecond() % 30));
        if (nextDelivery.isBefore(now)) {
            nextDelivery = nextDelivery.plusSeconds(30);
        }
        jobs.put("nextDelivery", nextDelivery.format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        LocalDateTime nextReport = now.toLocalDate().atTime(23, 59);
        if (now.isAfter(nextReport)) {
            nextReport = nextReport.plusDays(1);
        }
        jobs.put("nextReport", nextReport.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
        return jobs;
    }

    private Map<String, String> sysProps() {
        Map<String, String> sysProps = new LinkedHashMap<>();
        sysProps.put("timezone", System.getProperty("user.timezone"));
        sysProps.put("encoding", System.getProperty("file.encoding"));
        return sysProps;
    }

    private List<Map<String, Object>> services(Map<String, Object> db,
                                               Map<String, Object> storage,
                                               Map<String, Object> mail,
                                               Map<String, Object> scheduler,
                                               long uptimeMs) {
        List<Map<String, Object>> services = new ArrayList<>();
        services.add(service("web", "Web 服务", "running", "运行 " + formatDuration(uptimeMs)));
        services.add(service("api", "API 服务", "running", "运行 " + formatDuration(uptimeMs)));
        services.add(service("database", "数据库", status(db), "连接数 " + db.getOrDefault("activeConnections", 0) + "/" + db.getOrDefault("totalConnections", 0)));
        services.add(service("storage", "存储服务", status(storage), "可用空间 " + storage.getOrDefault("usableSpaceGb", 0) + "/" + storage.getOrDefault("totalSpaceGb", 0) + " GB"));
        services.add(service("scheduler", "任务调度", Boolean.TRUE.equals(scheduler.get("running")) ? "running" : "warning", "等待任务 " + scheduler.getOrDefault("queueSize", 0)));
        services.add(service("mail", "邮件服务", Boolean.TRUE.equals(mail.get("configured")) ? "running" : "warning", "成功率 " + mail.getOrDefault("successRate", 0.0) + "%"));
        return services;
    }

    private Map<String, Object> service(String key, String name, String status, String summary) {
        Map<String, Object> service = new LinkedHashMap<>();
        service.put("key", key);
        service.put("name", name);
        service.put("status", status);
        service.put("summary", summary);
        return service;
    }

    private Map<String, Object> jvm(Map<String, Long> memory) {
        Map<String, Object> jvm = new LinkedHashMap<>();
        jvm.put("memory", memory);
        long max = memory.getOrDefault("max", 0L);
        long used = memory.getOrDefault("used", 0L);
        jvm.put("memoryUsage", max == 0 ? 0.0 : Math.round(used * 10000.0 / max) / 100.0);
        return jvm;
    }

    private Map<String, Object> system(Runtime runtime, Map<String, Object> os, Map<String, Long> memory, RuntimeMXBean runtimeBean) {
        Map<String, Object> system = new LinkedHashMap<>();
        system.put("version", "4.11.0");
        system.put("os", os);
        system.put("cpu", runtime.availableProcessors() + " Core");
        system.put("memory", memory);
        system.put("uptime", formatDuration(runtimeBean.getUptime()));
        system.put("startTime", runtimeBean.getStartTime());
        return system;
    }

    private List<Map<String, Object>> endpoints(Map<String, Object> db, Map<String, Object> storage, Map<String, Object> mail) {
        List<Map<String, Object>> endpoints = new ArrayList<>();
        endpoints.add(endpoint("API 健康检查", "normal", 0));
        endpoints.add(endpoint("数据库连接", status(db).equals("running") ? "normal" : "error", db.get("latencyMs")));
        endpoints.add(endpoint("OSS 存储访问", status(storage).equals("running") ? "normal" : "error", storage.get("latencyMs")));
        endpoints.add(endpoint("邮件服务配置", Boolean.TRUE.equals(mail.get("configured")) ? "normal" : "warning", null));
        endpoints.add(endpoint("审核队列", auditQueueService.isRunning() ? "normal" : "warning", null));
        return endpoints;
    }

    private Map<String, Object> endpoint(String name, String status, Object latencyMs) {
        Map<String, Object> endpoint = new LinkedHashMap<>();
        endpoint.put("name", name);
        endpoint.put("status", status);
        endpoint.put("latencyMs", latencyMs);
        endpoint.put("lastCheckTime", LocalDateTime.now());
        return endpoint;
    }

    private String status(Map<String, Object> map) {
        Object value = map.get("status");
        return value == null ? "unknown" : String.valueOf(value);
    }

    private long countLetters(int status) {
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Letter::getStatus, status);
        Long count = letterMapper.selectCount(wrapper);
        return count == null ? 0L : count;
    }

    private double bytesToGb(long bytes) {
        return Math.round(bytes / 1024.0 / 1024.0 / 1024.0 * 100.0) / 100.0;
    }

    private String formatDuration(long millis) {
        long seconds = millis / 1000;
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        if (days > 0) {
            return days + "天" + hours + "小时";
        }
        if (hours > 0) {
            return hours + "小时" + minutes + "分钟";
        }
        return minutes + "分钟";
    }
}
