package com.unseenletter.controller;

import com.unseenletter.entity.Letter;
import com.unseenletter.service.*;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.RateLimiter;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/letter")
public class LetterController {

    private static final Logger logger = LoggerFactory.getLogger(LetterController.class);

    private final LetterService letterService;
    private final VerifyCodeService verifyCodeService;
    private final CaptchaService captchaService;
    private final AdminEntryController adminEntryController;
    private final SiteConfigService siteConfigService;
    private final SystemConfigService systemConfigService;
    private final SensitiveWordService sensitiveWordService;
    private final EmailBlacklistService emailBlacklistService;
    private final RateLimiter verifyCodeRateLimiter;
    private final RateLimiter submitRateLimiter;
    private final RateLimiter queryRateLimiter;

    @Value("${app.captcha.app-id:}")
    private String captchaAppId;

    @Value("${app.letter-key-prefix:LETTER}")
    private String letterKeyPrefix;

    @Value("${site.icp:}")
    private String siteIcp;

    @Value("${site.psn:}")
    private String sitePsn;

    public LetterController(LetterService letterService, VerifyCodeService verifyCodeService,
                            CaptchaService captchaService, AdminEntryController adminEntryController,
                            SiteConfigService siteConfigService, SystemConfigService systemConfigService,
                            SensitiveWordService sensitiveWordService,
                            EmailBlacklistService emailBlacklistService,
                            RateLimiter verifyCodeRateLimiter, RateLimiter submitRateLimiter,
                            RateLimiter queryRateLimiter) {
        this.letterService = letterService;
        this.verifyCodeService = verifyCodeService;
        this.captchaService = captchaService;
        this.adminEntryController = adminEntryController;
        this.siteConfigService = siteConfigService;
        this.systemConfigService = systemConfigService;
        this.sensitiveWordService = sensitiveWordService;
        this.emailBlacklistService = emailBlacklistService;
        this.verifyCodeRateLimiter = verifyCodeRateLimiter;
        this.submitRateLimiter = submitRateLimiter;
        this.queryRateLimiter = queryRateLimiter;
    }

    @GetMapping("/site-status")
    public Result<Map<String, Object>> getSiteStatus() {
        Map<String, Object> status = new HashMap<>();
        boolean maintenanceMode = siteConfigService.isMaintenanceMode();
        status.put("maintenanceMode", maintenanceMode);
        status.put("maintenanceNotice", maintenanceMode ? siteConfigService.getMaintenanceNotice() : "");
        status.put("siteNotice", siteConfigService.getSiteNotice());
        status.put("deliveryMinHours", systemConfigService.getDeliveryMinHours());
        status.put("captchaAppId", captchaAppId);
        status.put("letterKeyPrefix", letterKeyPrefix);
        status.put("siteIcp", siteIcp);
        status.put("sitePsn", sitePsn);
        return Result.success(status);
    }

    @PostMapping("/code")
    public Result<String> getVerifyCode(@RequestBody CodeRequest request,
                                         HttpServletRequest httpRequest) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        if (!verifyCodeRateLimiter.tryAcquire(clientIp)) {
            return Result.error("请求过于频繁，请稍后再试");
        }

        try {
            CaptchaService.CaptchaResult captchaResult = captchaService.verify(
                    request.getLotNumber(), request.getCaptchaOutput(), request.getPassToken(), request.getGenTime());
            if (!captchaResult.valid()) {
                return Result.error("图形验证失败：" + captchaResult.reason());
            }
            verifyCodeService.generateVerifyCode(request.getEmail());
            return Result.success("验证码已发送");
        } catch (RuntimeException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            logger.error("Failed to send verify code: {}", e.getMessage(), e);
            return Result.error("发送验证码失败，请稍后重试");
        }
    }

    @PostMapping("/submit")
    public Result<Letter> submitLetter(@Valid @RequestBody LetterSubmitRequest request,
                                        HttpServletRequest httpRequest) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        if (!submitRateLimiter.tryAcquire(clientIp,
                systemConfigService.getSubmitRateLimit(),
                systemConfigService.getSubmitRateWindow())) {
            return Result.error("提交过于频繁，请稍后再试");
        }

        try {
            // 维护模式检查
            if (siteConfigService.isMaintenanceMode()) {
                return Result.error(siteConfigService.getMaintenanceNotice());
            }

            // 收件人黑名单检查
            String blacklisted = emailBlacklistService.match(request.getTargetEmail());
            if (blacklisted != null) {
                return Result.error("该收件人邮箱不允许发送信件");
            }

            // 敏感词检查（署名、标题、内容分别检查，防止边界绕过）
            String sensitiveInSender = sensitiveWordService.match(request.getSenderName());
            if (sensitiveInSender != null) {
                return Result.error("寄件人署名包含不允许的词汇");
            }
            String sensitiveInTitle = sensitiveWordService.match(request.getTitle());
            if (sensitiveInTitle != null) {
                return Result.error("信件标题包含不允许的词汇");
            }
            String sensitiveInContent = sensitiveWordService.match(request.getContent());
            if (sensitiveInContent != null) {
                return Result.error("信件内容包含不允许的词汇");
            }

            // 先校验投递时间，避免因时间不合法白白消耗用户的邮箱验证码
            int minHours = systemConfigService.getDeliveryMinHours();
            if (request.getScheduledTime().isBefore(LocalDateTime.now().plusHours(minHours))) {
                return Result.error("发送日期需晚于当前时间至少" + minHours + "小时");
            }

            if (!verifyCodeService.validateVerifyCode(request.getUserEmail(), request.getVerifyCode())) {
                return Result.error("验证码无效或已过期");
            }

            Letter letter = new Letter();
            letter.setSenderName(request.getSenderName());
            letter.setTargetEmail(request.getTargetEmail());
            letter.setUserEmail(request.getUserEmail());
            letter.setTitle(request.getTitle());
            letter.setContent(request.getContent());
            letter.setImageUrl(request.getImageUrl());
            letter.setScheduledTime(request.getScheduledTime());

            Letter savedLetter = letterService.submitLetter(letter);
            return Result.success(savedLetter);
        } catch (Exception e) {
            return Result.error(e.getMessage());
        }
    }

    @PostMapping("/query")
    public Result<Map<String, Object>> queryLetter(
            @RequestBody QueryRequest request,
            HttpServletRequest httpRequest) {
        String clientIp = IpUtil.getClientIp(httpRequest);
        if (!queryRateLimiter.tryAcquire(clientIp,
                systemConfigService.getQueryRateLimit(),
                systemConfigService.getQueryRateWindow())) {
            return Result.error("查询过于频繁，请稍后再试");
        }

        try {
            // 图形认证验证（所有查询都需要，包括管理员密钥）
            CaptchaService.CaptchaResult captchaResult = captchaService.verify(
                    request.getLotNumber(), request.getCaptchaOutput(), request.getPassToken(), request.getGenTime());
            if (!captchaResult.valid()) {
                return Result.error("图形验证失败：" + captchaResult.reason());
            }

            // 检查是否为管理员密钥
            if (adminEntryController.isAdminKey(request.getKey())) {
                String ticket = adminEntryController.generateTicket();
                Map<String, Object> result = new HashMap<>();
                result.put("r", ticket);
                return Result.success(result);
            }

            Map<String, Object> result = letterService.queryLetterStatus(request.getKey());
            return Result.success(result);
        } catch (Exception e) {
            logger.error("Query letter failed: {}", e.getMessage(), e);
            return Result.error("查询失败，请稍后重试");
        }
    }

    @Data
    public static class CodeRequest {
        @com.fasterxml.jackson.annotation.JsonProperty("email")
        private String email;
        @com.fasterxml.jackson.annotation.JsonProperty("lot_number")
        private String lotNumber;
        @com.fasterxml.jackson.annotation.JsonProperty("captcha_output")
        private String captchaOutput;
        @com.fasterxml.jackson.annotation.JsonProperty("pass_token")
        private String passToken;
        @com.fasterxml.jackson.annotation.JsonProperty("gen_time")
        private String genTime;
    }

    @Data
    public static class QueryRequest {
        private String key;
        @com.fasterxml.jackson.annotation.JsonProperty("lot_number")
        private String lotNumber;
        @com.fasterxml.jackson.annotation.JsonProperty("captcha_output")
        private String captchaOutput;
        @com.fasterxml.jackson.annotation.JsonProperty("pass_token")
        private String passToken;
        @com.fasterxml.jackson.annotation.JsonProperty("gen_time")
        private String genTime;
    }

    @Data
    public static class LetterSubmitRequest {
        @NotBlank(message = "请填写寄件人署名")
        @Size(max = 50, message = "寄件人署名不能超过50字")
        private String senderName;

        @NotBlank(message = "请填写收件人邮箱")
        @Email(message = "收件人邮箱格式不正确")
        @Size(max = 255, message = "收件人邮箱过长")
        private String targetEmail;

        @NotBlank(message = "请填写发件人邮箱")
        @Email(message = "发件人邮箱格式不正确")
        @Size(max = 255, message = "发件人邮箱过长")
        private String userEmail;

        @NotBlank(message = "请填写信件标题")
        @Size(max = 100, message = "信件标题不能超过100字")
        private String title;

        @NotBlank(message = "请填写信件正文")
        @Size(max = 5000, message = "信件正文不能超过5000字")
        private String content;

        @Size(max = 1500, message = "图片链接总长度超出限制")
        private String imageUrl;

        @NotNull(message = "请选择预约投递时间")
        @DateTimeFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        private LocalDateTime scheduledTime;

        @NotBlank(message = "请填写邮箱验证码")
        @Size(max = 16, message = "验证码格式不正确")
        private String verifyCode;
    }
}
