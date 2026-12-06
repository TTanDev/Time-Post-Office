package com.unseenletter.job;

import com.unseenletter.mapper.LetterMapper;
import com.unseenletter.service.MailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

@Component
public class DailyReportJob {

    private static final Logger logger = LoggerFactory.getLogger(DailyReportJob.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final LetterMapper letterMapper;
    private final MailService mailService;

    @Value("${admin.alert-email:}")
    private String alertEmail;

    public DailyReportJob(LetterMapper letterMapper, MailService mailService) {
        this.letterMapper = letterMapper;
        this.mailService = mailService;
    }

    /**
     * 每天下午11:59执行
     */
    @Scheduled(cron = "0 59 23 * * ?")
    public void sendDailyReport() {
        if (alertEmail == null || alertEmail.isBlank()) {
            logger.debug("Daily report skipped: admin.alert-email is not configured");
            return;
        }
        logger.info("Daily report job started");

        try {
            LocalDate today = LocalDate.now();
            LocalDateTime startOfDay = today.atStartOfDay();
            LocalDateTime endOfDay = today.atTime(LocalTime.MAX);
            LocalDate yesterday = today.minusDays(1);
            LocalDateTime startYesterday = yesterday.atStartOfDay();
            LocalDateTime endYesterday = yesterday.atTime(LocalTime.MAX);

            // 复用 LetterMapper.getStatistics() 单次 SQL 查询
            Map<String, Object> stats = letterMapper.getStatistics(startOfDay, endOfDay, startYesterday, endYesterday);
            if (stats == null) {
                stats = new HashMap<>();
                stats.put("todayNew", 0);
                stats.put("todayApproved", 0);
                stats.put("todayBlocked", 0);
                stats.put("todayFlagged", 0);
                stats.put("pendingReview", 0);
            }

            // 发送邮件
            Map<String, String> params = new HashMap<>();
            params.put("reportDate", today.format(DATE_FORMATTER));
            params.put("newCount", String.valueOf(stats.get("todayNew")));
            params.put("approvedCount", String.valueOf(stats.get("todayApproved")));
            params.put("blockedCount", String.valueOf(stats.get("todayBlocked")));
            params.put("flaggedCount", String.valueOf(stats.get("todayFlagged")));
            params.put("pendingReviewCount", String.valueOf(stats.get("pendingReview")));

            mailService.sendMail(alertEmail, "daily_report", params);
            logger.info("Daily report sent: new={}, approved={}, blocked={}, flagged={}, pendingReview={}",
                    stats.get("todayNew"), stats.get("todayApproved"), stats.get("todayBlocked"),
                    stats.get("todayFlagged"), stats.get("pendingReview"));

        } catch (Exception e) {
            logger.error("Failed to send daily report: {}", e.getMessage(), e);
        }
    }
}
