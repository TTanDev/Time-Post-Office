package com.unseenletter.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.unseenletter.util.KeyGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class VerifyCodeService {

    private static final Logger logger = LoggerFactory.getLogger(VerifyCodeService.class);
    private static final int MAX_FAILED_ATTEMPTS = 5;

    private final MailService mailService;
    private final SystemConfigService systemConfigService;

    private Cache<String, CodeEntry> codeCache;
    private Cache<String, Long> lastSendCache;

    @Value("${app.verify-code-expire:300}")
    private int defaultVerifyCodeExpire;

    @Value("${app.verify-code-interval:60}")
    private int defaultVerifyCodeInterval;

    private record CodeEntry(String code, long expireAtMs, AtomicInteger failedAttempts) {}

    public VerifyCodeService(MailService mailService, SystemConfigService systemConfigService) {
        this.mailService = mailService;
        this.systemConfigService = systemConfigService;
    }

    @PostConstruct
    public void init() {
        this.codeCache = Caffeine.newBuilder()
                .maximumSize(10000)
                .expireAfterWrite(30, TimeUnit.MINUTES)
                .build();
        this.lastSendCache = Caffeine.newBuilder()
                .maximumSize(10000)
                .expireAfterWrite(15, TimeUnit.MINUTES)
                .build();
        logger.info("VerifyCodeCache initialized: defaultExpire={}s, defaultInterval={}s",
                defaultVerifyCodeExpire, defaultVerifyCodeInterval);
    }

    public String generateVerifyCode(String email) {
        if (email == null || !email.trim().matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
            throw new RuntimeException("邮箱格式不正确");
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        int interval = systemConfigService.getIntValue("verify_code_interval", defaultVerifyCodeInterval);
        int expireSeconds = systemConfigService.getIntValue("verify_code_expire", defaultVerifyCodeExpire);

        Long lastSend = lastSendCache.getIfPresent(normalizedEmail);
        long nowSec = System.currentTimeMillis() / 1000;
        if (lastSend != null && nowSec - lastSend < interval) {
            throw new RuntimeException("请求过于频繁，请" + interval + "秒后再试");
        }

        String code = KeyGenerator.generateVerifyCode();
        long expireAtMs = System.currentTimeMillis() + expireSeconds * 1000L;
        codeCache.put(normalizedEmail, new CodeEntry(code, expireAtMs, new AtomicInteger(0)));
        lastSendCache.put(normalizedEmail, nowSec);

        Map<String, String> params = new HashMap<>();
        params.put("code", code);
        mailService.sendMail(normalizedEmail, "verify_code", params);

        return code;
    }

    public boolean validateVerifyCode(String email, String code) {
        if (email == null || code == null) return false;
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        String trimmedCode = code.trim();
        CodeEntry entry = codeCache.getIfPresent(normalizedEmail);
        if (entry == null) {
            return false;
        }
        if (System.currentTimeMillis() > entry.expireAtMs()) {
            codeCache.asMap().remove(normalizedEmail, entry);
            return false;
        }
        if (entry.code().equals(trimmedCode)) {
            // 原子消费，防止并发提交重放同一验证码
            return codeCache.asMap().remove(normalizedEmail, entry);
        }
        if (entry.failedAttempts().incrementAndGet() >= MAX_FAILED_ATTEMPTS) {
            codeCache.asMap().remove(normalizedEmail, entry);
        }
        return false;
    }
}
