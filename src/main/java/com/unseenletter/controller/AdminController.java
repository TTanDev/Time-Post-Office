package com.unseenletter.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.AdminLoginLog;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import com.unseenletter.service.*;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.RateLimiter;
import com.unseenletter.util.Result;
import com.unseenletter.util.XssUtil;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final LetterService letterService;
    private final LetterMapper letterMapper;
    private final LoginAlertService loginAlertService;
    private final AdminLoginLogService loginLogService;
    private final AdminTokenService tokenService;
    private final OperationLogService operationLogService;
    private final MailService mailService;
    private final RateLimiter adminLoginRateLimiter;
    private final AdminHealthService adminHealthService;
    private final AdminSessionService sessionService;
    private final MfaGateService mfaGateService;
    private final TrustedDeviceService trustedDeviceService;
    private final AdminLoginAuditService loginAuditService;

    @Value("${admin.key}")
    private String adminKey;

    private static final String REFRESH_COOKIE = "admin_rt";
    private static final String PAGE_COOKIE = "admin_pg";
    private static final int REFRESH_MAX_AGE = 7 * 24 * 3600; // 7 days
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // 导出任务状态存储（10分钟自动过期）
    private final Cache<String, Map<String, Object>> exportTasks = Caffeine.newBuilder()
            .maximumSize(100)
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .build();

    public AdminController(LetterService letterService, LetterMapper letterMapper,
                           LoginAlertService loginAlertService, AdminLoginLogService loginLogService,
                           AdminTokenService tokenService, OperationLogService operationLogService,
                           MailService mailService, RateLimiter adminLoginRateLimiter,
                           AdminHealthService adminHealthService,
                           AdminSessionService sessionService, MfaGateService mfaGateService,
                           TrustedDeviceService trustedDeviceService,
                           AdminLoginAuditService loginAuditService) {
        this.letterService = letterService;
        this.letterMapper = letterMapper;
        this.loginAlertService = loginAlertService;
        this.loginLogService = loginLogService;
        this.tokenService = tokenService;
        this.operationLogService = operationLogService;
        this.mailService = mailService;
        this.adminLoginRateLimiter = adminLoginRateLimiter;
        this.adminHealthService = adminHealthService;
        this.sessionService = sessionService;
        this.mfaGateService = mfaGateService;
        this.trustedDeviceService = trustedDeviceService;
        this.loginAuditService = loginAuditService;
    }

    @PostMapping("/login")
    public Result<Map<String, Object>> login(@RequestBody Map<String, String> body,
                                              HttpServletRequest request,
                                              HttpServletResponse response) {
        String clientIp = IpUtil.getClientIp(request);
        if (!adminLoginRateLimiter.tryAcquire(clientIp)) {
            return Result.error(429, "登录尝试过于频繁，请稍后再试");
        }

        String key = body.get("key");
        if (key == null || !constantTimeEquals(adminKey, key)) {
            return Result.error(403, "管理员密钥无效");
        }

        // 已配置二次验证因子时，这里不再直接下发登录态，必须先完成验证
        if (mfaGateService.isMfaRequired()) {
            // 受信任设备（30 天免二次验证）直接放行
            if (trustedDeviceService.isValid(request, request.getHeader("User-Agent"))) {
                String trustedAccess = sessionService.issueSession(response);
                loginAuditService.recordSuccess(request, AdminLoginAuditService.METHOD_TRUSTED_DEVICE);
                Map<String, Object> trustedData = new HashMap<>();
                trustedData.put("accessToken", trustedAccess);
                return Result.success(trustedData);
            }
            String pending = mfaGateService.createPending(clientIp, request.getHeader("User-Agent"));
            sessionService.setMfaCookie(response, pending, mfaGateService.pendingTtlSeconds());
            Map<String, Object> pendingData = new HashMap<>();
            pendingData.put("needMfa", true);
            pendingData.put("verifyUrl", "/admin/verify");
            return Result.success(pendingData);
        }

        String accessToken = sessionService.issueSession(response);

        Map<String, Object> data = new HashMap<>();
        data.put("accessToken", accessToken);

        loginAuditService.recordSuccess(request, AdminLoginAuditService.METHOD_NONE);

        return Result.success(data);
    }

    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(HttpServletRequest request,
                                                HttpServletResponse response) {
        String refreshToken = extractRefreshCookie(request);
        String pageToken = extractCookie(request, PAGE_COOKIE);
        if (refreshToken == null || !tokenService.validateRefreshToken(refreshToken)
                || pageToken == null || !tokenService.validatePageToken(pageToken)) {
            return Result.error(401, "refreshToken expired or invalid");
        }

        // Rotate: invalidate old, generate new pair
        String[] pair = tokenService.rotate(refreshToken);
        String newAccess = pair[0];
        String newRefresh = pair[1];

        setRefreshCookie(response, newRefresh);

        Map<String, Object> data = new HashMap<>();
        data.put("accessToken", newAccess);
        return Result.success(data);
    }

    @PostMapping("/logout")
    public Result<String> logout(HttpServletRequest request, HttpServletResponse response) {
        String accessToken = request.getHeader("Admin-Token");
        String refreshToken = extractRefreshCookie(request);
        String pageToken = extractCookie(request, PAGE_COOKIE);

        if (accessToken != null) tokenService.invalidateAccessToken(accessToken);
        if (refreshToken != null) tokenService.invalidateRefreshToken(refreshToken);
        if (pageToken != null) tokenService.invalidatePageToken(pageToken);

        // Clear cookie
        response.addCookie(buildCookie(REFRESH_COOKIE, "", 0));
        response.addCookie(buildCookie(PAGE_COOKIE, "", 0));

        return Result.success("OK");
    }

    private void setRefreshCookie(HttpServletResponse response, String token) {
        response.addCookie(buildCookie(REFRESH_COOKIE, token, REFRESH_MAX_AGE));
    }

    private void setPageCookie(HttpServletResponse response, String token) {
        response.addCookie(buildCookie(PAGE_COOKIE, token, REFRESH_MAX_AGE));
    }

    private Cookie buildCookie(String name, String value, int maxAge) {
        Cookie cookie = new Cookie(name, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/");
        cookie.setMaxAge(maxAge);
        cookie.setAttribute("SameSite", "Lax");
        return cookie;
    }

    private String extractRefreshCookie(HttpServletRequest request) {
        return extractCookie(request, REFRESH_COOKIE);
    }

    private String extractCookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null) return null;
        for (Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    @GetMapping("/list")
    public Result<Map<String, Object>> listLetters(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String key,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String reason) {
        try {
            size = Math.min(size, 100);
            String search = keyword != null && !keyword.isBlank() ? keyword : key;
            Page<Letter> letterPage = letterService.listLetters(page, size, status, search, reason);

            Map<String, Object> result = new HashMap<>();
            result.put("records", letterPage.getRecords());
            result.put("total", letterPage.getTotal());
            result.put("pages", letterPage.getPages());
            result.put("current", letterPage.getCurrent());
            result.put("size", letterPage.getSize());

            return Result.success(result);
        } catch (Exception e) {
            return Result.error("查询失败：" + e.getMessage());
        }
    }

    @GetMapping("/login-logs")
    public Result<Map<String, Object>> listLoginLogs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            size = Math.min(size, 100);
            Page<AdminLoginLog> logPage = loginLogService.list(page, size);
            Map<String, Object> result = new HashMap<>();
            result.put("records", logPage.getRecords());
            result.put("total", logPage.getTotal());
            result.put("pages", logPage.getPages());
            result.put("current", logPage.getCurrent());
            return Result.success(result);
        } catch (Exception e) {
            return Result.error("查询失败：" + e.getMessage());
        }
    }

    @PostMapping("/audit")
    public Result<String> auditLetter(@RequestBody AuditRequest request, HttpServletRequest httpRequest) {
        if (request.status() == null || (request.status() != 0 && request.status() != 1 && request.status() != 3)) {
            return Result.error("无效的状态值");
        }
        try {
            boolean success = letterService.auditLetter(request.letterId(), request.status());
            if (success) {
                operationLogService.log("audit", request.letterId(),
                        "审核信件: status=" + request.status(), IpUtil.getClientIp(httpRequest));
                return Result.success("OK");
            } else {
                return Result.error("信件未找到");
            }
        } catch (Exception e) {
            return Result.error("审核失败：" + e.getMessage());
        }
    }

    @PostMapping("/second-review")
    public Result<String> secondReview(@RequestBody SecondReviewRequest request, HttpServletRequest httpRequest) {
        try {
            boolean success = letterService.secondReview(request.letterId(), request.secondReviewStatus());
            if (success) {
                operationLogService.log("second_review", request.letterId(),
                        "二审信件: status=" + request.secondReviewStatus(), IpUtil.getClientIp(httpRequest));
                return Result.success("OK");
            } else {
                return Result.error("信件未找到或状态不允许二审");
            }
        } catch (Exception e) {
            return Result.error("二审失败：" + e.getMessage());
        }
    }

    @PostMapping("/delete")
    public Result<String> deleteLetter(@RequestBody DeleteRequest request, HttpServletRequest httpRequest) {
        try {
            boolean success = letterService.deleteLetter(request.letterId());
            if (success) {
                operationLogService.log("delete", request.letterId(), "删除信件", IpUtil.getClientIp(httpRequest));
                return Result.success("OK");
            } else {
                return Result.error("删除失败");
            }
        } catch (Exception e) {
            return Result.error("删除失败：" + e.getMessage());
        }
    }

    @GetMapping("/preview")
    public Result<Letter> previewLetter(@RequestParam Long letterId) {
        try {
            Letter letter = letterService.getLetterById(letterId);
            if (letter == null) {
                return Result.error("信件未找到");
            }
            return Result.success(letter);
        } catch (Exception e) {
            return Result.error("预览失败：" + e.getMessage());
        }
    }

    /**
     * 数据统计面板（单次SQL查询）
     */
    @GetMapping("/statistics")
    public Result<Map<String, Object>> getStatistics() {
        try {
            LocalDate today = LocalDate.now();
            LocalDateTime startOfDay = today.atStartOfDay();
            LocalDateTime endOfDay = today.atTime(LocalTime.MAX);
            LocalDate yesterday = today.minusDays(1);
            LocalDateTime startYesterday = yesterday.atStartOfDay();
            LocalDateTime endYesterday = yesterday.atTime(LocalTime.MAX);

            Map<String, Object> stats = letterMapper.getStatistics(startOfDay, endOfDay, startYesterday, endYesterday);

            // 确保返回值不为null
            if (stats == null) {
                stats = new HashMap<>();
            }
            normalizeStats(stats);
            stats.put("todayNewChange", calcChangeRate(getLong(stats, "todayNew"), getLong(stats, "yesterdayNew")));
            stats.put("todayApprovedChange", calcChangeRate(getLong(stats, "todayApproved"), getLong(stats, "yesterdayApproved")));
            stats.put("todayBlockedChange", calcChangeRate(getLong(stats, "todayBlocked"), getLong(stats, "yesterdayBlocked")));

            Map<String, Object> cards = new LinkedHashMap<>();
            cards.put("totalLetters", getLong(stats, "totalLetters"));
            cards.put("todayNew", metric(getLong(stats, "todayNew"), getLong(stats, "yesterdayNew")));
            cards.put("todayApproved", metric(getLong(stats, "todayApproved"), getLong(stats, "yesterdayApproved")));
            cards.put("todayBlocked", metric(getLong(stats, "todayBlocked"), getLong(stats, "yesterdayBlocked")));
            cards.put("pendingReview", getLong(stats, "pendingReview"));
            cards.put("pendingAudit", getLong(stats, "pendingAudit"));
            cards.put("todayDelivered", getLong(stats, "todayDelivered"));
            cards.put("deliveredLetters", getLong(stats, "deliveredLetters"));
            stats.put("cards", cards);

            stats.put("overview", buildOverview(7));

            return Result.success(stats);
        } catch (Exception e) {
            return Result.error("获取统计失败：" + e.getMessage());
        }
    }

    /**
     * 趋势数据（支持7天/30天）
     */
    @GetMapping("/statistics/trend")
    public Result<List<Map<String, Object>>> getTrend(@RequestParam(defaultValue = "7") int days) {
        try {
            days = Math.min(days, 90);
            LocalDate today = LocalDate.now();
            LocalDateTime startDate = today.minusDays(days - 1).atStartOfDay();

            // 单次 SQL 查询
            List<Map<String, Object>> dbResult = letterMapper.getTrend(startDate);

            // 构建完整日期序列（补零）
            Map<String, Map<String, Long>> countMap = new HashMap<>();
            for (Map<String, Object> row : dbResult) {
                String date = row.get("date").toString();
                // MySQL DATE 返回 yyyy-MM-dd，截取 MM-dd
                Map<String, Long> item = new HashMap<>();
                item.put("newCount", getLong(row, "newCount"));
                item.put("approvedCount", getLong(row, "approvedCount"));
                item.put("blockedCount", getLong(row, "blockedCount"));
                countMap.put(date.substring(5), item);
            }

            List<Map<String, Object>> trend = new ArrayList<>();
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM-dd");
            for (int i = days - 1; i >= 0; i--) {
                LocalDate date = today.minusDays(i);
                String key = date.format(fmt);
                Map<String, Long> item = countMap.getOrDefault(key, Map.of("newCount", 0L, "approvedCount", 0L, "blockedCount", 0L));
                Map<String, Object> day = new HashMap<>();
                day.put("date", key);
                day.put("count", item.getOrDefault("newCount", 0L));
                day.put("newCount", item.getOrDefault("newCount", 0L));
                day.put("approvedCount", item.getOrDefault("approvedCount", 0L));
                day.put("blockedCount", item.getOrDefault("blockedCount", 0L));
                trend.add(day);
            }

            return Result.success(trend);
        } catch (Exception e) {
            return Result.error("获取趋势失败：" + e.getMessage());
        }
    }

    @GetMapping("/statistics/overview")
    public Result<Map<String, Object>> getStatisticsOverview(@RequestParam(defaultValue = "7") int days) {
        try {
            days = Math.min(Math.max(days, 1), 90);
            return Result.success(buildOverview(days));
        } catch (Exception e) {
            return Result.error("获取数据概览失败：" + e.getMessage());
        }
    }

    /**
     * 系统健康状态
     */
    @GetMapping("/health")
    public Result<Map<String, Object>> getHealth() {
        return Result.success(adminHealthService.getHealth());
    }

    private long countLetters(java.util.function.Consumer<LambdaQueryWrapper<Letter>> customizer) {
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
        customizer.accept(wrapper);
        Long count = letterMapper.selectCount(wrapper);
        return count == null ? 0L : count;
    }

    private void normalizeStats(Map<String, Object> stats) {
        List<String> keys = List.of(
                "totalLetters", "todayNew", "yesterdayNew",
                "todayApproved", "yesterdayApproved",
                "todayBlocked", "yesterdayBlocked",
                "todayFlagged", "pendingReview", "pendingAudit",
                "deliveredLetters", "todayDelivered");
        for (String key : keys) {
            stats.putIfAbsent(key, 0L);
        }
    }

    private long getLong(Map<String, Object> map, String key) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) {
            return 0L;
        }
        Object value = map.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private double calcChangeRate(long current, long previous) {
        if (previous == 0L) {
            return current == 0L ? 0.0 : 100.0;
        }
        return round2((current - previous) * 100.0 / previous);
    }

    private Map<String, Object> metric(long current, long previous) {
        Map<String, Object> metric = new LinkedHashMap<>();
        metric.put("value", current);
        metric.put("previous", previous);
        metric.put("delta", current - previous);
        metric.put("deltaRate", calcChangeRate(current, previous));
        return metric;
    }

    private Map<String, Object> buildOverview(int days) {
        int safeDays = Math.min(Math.max(days, 1), 90);
        LocalDate today = LocalDate.now();
        LocalDateTime currentStart = today.minusDays(safeDays - 1L).atStartOfDay();
        LocalDateTime currentEnd = today.atTime(LocalTime.MAX);
        LocalDateTime previousStart = today.minusDays(safeDays * 2L - 1L).atStartOfDay();
        LocalDateTime previousEnd = today.minusDays(safeDays).atTime(LocalTime.MAX);

        Map<String, Object> current = Optional.ofNullable(letterMapper.getOverview(currentStart, currentEnd)).orElseGet(HashMap::new);
        Map<String, Object> previous = Optional.ofNullable(letterMapper.getOverview(previousStart, previousEnd)).orElseGet(HashMap::new);

        Map<String, Object> overview = new LinkedHashMap<>();
        overview.put("days", safeDays);
        overview.put("approvalRate", rateMetric(rate(getLong(current, "approved"), getLong(current, "completed")),
                rate(getLong(previous, "approved"), getLong(previous, "completed"))));
        overview.put("blockRate", rateMetric(rate(getLong(current, "blocked"), getLong(current, "completed")),
                rate(getLong(previous, "blocked"), getLong(previous, "completed"))));
        overview.put("avgProcessMinutes", rateMetric(secondsToMinutes(current.get("avgProcessSeconds")),
                secondsToMinutes(previous.get("avgProcessSeconds"))));
        overview.put("secondReviewApprovalRate", rateMetric(rate(getLong(current, "secondReviewApproved"), getLong(current, "secondReviewTotal")),
                rate(getLong(previous, "secondReviewApproved"), getLong(previous, "secondReviewTotal"))));
        return overview;
    }

    private Map<String, Object> rateMetric(double current, double previous) {
        Map<String, Object> metric = new LinkedHashMap<>();
        metric.put("value", current);
        metric.put("previous", previous);
        metric.put("delta", round2(current - previous));
        return metric;
    }

    private double rate(long part, long total) {
        if (total <= 0L) {
            return 0.0;
        }
        return round2(part * 100.0 / total);
    }

    private double secondsToMinutes(Object value) {
        if (value == null) {
            return 0.0;
        }
        double seconds;
        if (value instanceof Number number) {
            seconds = number.doubleValue();
        } else {
            try {
                seconds = Double.parseDouble(String.valueOf(value));
            } catch (NumberFormatException e) {
                return 0.0;
            }
        }
        return round2(seconds / 60.0);
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * 邮件模板预览
     */
    private static final Set<String> ALLOWED_TEMPLATES = Set.of(
            "verify_code", "submit_success", "final_delivery",
            "sender_notify", "admin_login_alert", "daily_report", "resource_alert");

    @GetMapping("/mail-preview")
    public Result<String> previewMailTemplate(@RequestParam String templateId) {
        if (!ALLOWED_TEMPLATES.contains(templateId)) {
            return Result.error("不允许的模板ID");
        }
        try {
            String templatePath = "templates/mail/" + templateId + ".html";
            ClassPathResource resource = new ClassPathResource(templatePath);
            String content = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return Result.success(content);
        } catch (Exception e) {
            return Result.error("模板不存在");
        }
    }

    /**
     * 启动导出任务
     */
    @PostMapping("/export/start")
    public Result<Map<String, String>> startExport(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String type = (String) body.getOrDefault("type", "all");
        Integer status = "intercepted".equals(type) ? Letter.STATUS_BLOCKED : null;
        String taskId = UUID.randomUUID().toString();

        // 初始化任务状态
        Map<String, Object> task = new HashMap<>();
        task.put("status", "processing");
        task.put("progress", 0);
        task.put("total", 0);
        task.put("filename", "");
        exportTasks.put(taskId, task);

        // 异步执行导出
        String clientIp = IpUtil.getClientIp(request);
        java.util.concurrent.CompletableFuture.runAsync(() -> executeExport(taskId, status, type, clientIp));

        Map<String, String> result = new HashMap<>();
        result.put("taskId", taskId);
        return Result.success(result);
    }

    /**
     * 查询导出任务状态
     */
    @GetMapping("/export/status")
    public Result<Map<String, Object>> getExportStatus(@RequestParam String taskId) {
        Map<String, Object> task = exportTasks.getIfPresent(taskId);
        if (task == null) {
            return Result.error("任务不存在");
        }
        // 如果任务完成，返回后清理任务
        if ("done".equals(task.get("status")) || "error".equals(task.get("status"))) {
            Map<String, Object> result = new HashMap<>(task);
            exportTasks.invalidate(taskId);
            return Result.success(result);
        }
        return Result.success(task);
    }

    /**
     * 批量删除信件
     */
    @PostMapping("/batch-delete")
    public Result<String> batchDelete(@RequestBody Map<String, List<Long>> body, HttpServletRequest httpRequest) {
        List<Long> ids = body.get("ids");
        if (ids == null || ids.isEmpty()) {
            return Result.error("缺少信件ID");
        }
        if (ids.size() > 100) {
            return Result.error("单次最多删除100条");
        }
        try {
            int success = 0;
            int failed = 0;
            for (Long id : ids) {
                try {
                    if (letterService.deleteLetter(id)) {
                        success++;
                    } else {
                        failed++;
                    }
                } catch (Exception e) {
                    failed++;
                }
            }
            operationLogService.log("batch_delete", null,
                    "批量删除: " + success + " 成功, " + failed + " 失败", IpUtil.getClientIp(httpRequest));
            if (failed == 0) {
                return Result.success("OK");
            } else {
                return Result.error("部分删除失败：" + success + " 成功, " + failed + " 失败");
            }
        } catch (Exception e) {
            return Result.error("批量删除失败：" + e.getMessage());
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 执行导出（异步）
     */
    private void executeExport(String taskId, Integer status, String type, String clientIp) {
        try {
            Map<String, Object> task = exportTasks.getIfPresent(taskId);

            // 查询数据
            LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
            if (status != null) {
                wrapper.eq(Letter::getStatus, status);
            }
            wrapper.orderByDesc(Letter::getCreateTime);
            List<Letter> letters = letterMapper.selectList(wrapper);

            task.put("total", letters.size());
            task.put("progress", 10);

            // 生成文件名
            String timestamp = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String filename = "intercepted".equals(type) ?
                    "letters-Intercept-" + timestamp + ".csv" :
                    "letters-all-" + timestamp + ".csv";
            task.put("filename", filename);

            // 构建 CSV
            StringBuilder sb = new StringBuilder();
            sb.append("ID,凭证码,发件人,收件人,用户邮箱,标题,投递时间,创建时间,状态,被标记,审核原因\n");

            String[] statusText = {"审核中", "已通过", "已投递", "违规拦截", "被标记"};
            int processed = 0;

            for (Letter l : letters) {
                sb.append(l.getId()).append(",");
                sb.append(escapeCsv(l.getLetterKey())).append(",");
                sb.append(escapeCsv(XssUtil.unescape(l.getSenderName()))).append(",");
                sb.append(escapeCsv(l.getTargetEmail())).append(",");
                sb.append(escapeCsv(l.getUserEmail())).append(",");
                sb.append(escapeCsv(XssUtil.unescape(l.getTitle()))).append(",");
                sb.append(l.getScheduledTime() != null ? l.getScheduledTime().format(DATE_FORMATTER) : "").append(",");
                sb.append(l.getCreateTime() != null ? l.getCreateTime().format(DATE_FORMATTER) : "").append(",");
                sb.append(l.getStatus() >= 0 && l.getStatus() < statusText.length ? statusText[l.getStatus()] : "未知").append(",");
                sb.append(l.getIsFlagged() == 1 ? "是" : "否").append(",");
                sb.append(escapeCsv(l.getAuditReason())).append("\n");

                processed++;
                int progress = 10 + (int) ((processed * 80.0) / letters.size());
                task.put("progress", progress);
            }

            task.put("progress", 95);
            task.put("csvContent", sb.toString());
            task.put("progress", 100);
            task.put("status", "done");

            operationLogService.log("export", null, "导出信件: " + letters.size() + " 条 (" + type + ")", clientIp);
        } catch (Exception e) {
            Map<String, Object> task = exportTasks.getIfPresent(taskId);
            if (task != null) {
                task.put("status", "error");
                task.put("error", e.getMessage());
            }
        }
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    public record AuditRequest(Long letterId, Integer status) {}
    public record DeleteRequest(Long letterId) {}
    public record SecondReviewRequest(Long letterId, Integer secondReviewStatus) {}
}
