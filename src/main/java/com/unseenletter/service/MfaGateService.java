package com.unseenletter.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.unseenletter.entity.AdminMfaFactor;
import com.unseenletter.mapper.AdminMfaFactorMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.PostConstruct;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 二次验证闸门：负责"待验证状态"的临时凭证，以及是否需要二次验证的判定。
 */
@Service
public class MfaGateService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AdminMfaFactorMapper factorMapper;

    @Value("${admin.mfa.enabled:true}")
    private boolean enabled;

    @Value("${admin.mfa.pending-ttl-seconds:300}")
    private int pendingTtlSeconds;

    @Value("${admin.mfa.max-attempts:5}")
    private int maxAttempts;

    private Cache<String, Pending> pendingCache;

    public MfaGateService(AdminMfaFactorMapper factorMapper) {
        this.factorMapper = factorMapper;
    }

    public static class Pending {
        private final String ip;
        private final String uaHash;
        private final AtomicInteger attempts = new AtomicInteger();
        private final long createdAt = System.currentTimeMillis();

        Pending(String ip, String uaHash) {
            this.ip = ip;
            this.uaHash = uaHash;
        }

        public int attempts() {
            return attempts.get();
        }

        public long createdAt() {
            return createdAt;
        }
    }

    @PostConstruct
    public void init() {
        pendingCache = Caffeine.newBuilder()
                .maximumSize(200)
                .expireAfterWrite(pendingTtlSeconds, TimeUnit.SECONDS)
                .build();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 只有存在已启用的因子时才强制二次验证；一个都没有就保持原流程 */
    public boolean isMfaRequired() {
        if (!enabled) {
            return false;
        }
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getEnabled, 1);
        Long count = factorMapper.selectCount(wrapper);
        return count != null && count > 0;
    }

    public String createPending(String ip, String userAgent) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        pendingCache.put(token, new Pending(ip, hash(userAgent)));
        return token;
    }

    /** 校验临时凭证：token 有效且 IP、UA 未变 */
    public Pending find(String token, String ip, String userAgent) {
        if (token == null) {
            return null;
        }
        Pending pending = pendingCache.getIfPresent(token);
        if (pending == null) {
            return null;
        }
        if (!pending.ip.equals(ip) || !pending.uaHash.equals(hash(userAgent))) {
            pendingCache.invalidate(token);
            return null;
        }
        return pending;
    }

    /**
     * 记录一次失败。
     *
     * @return 剩余可用次数；返回 0 表示已锁定并作废凭证
     */
    public int registerFailure(String token) {
        Pending pending = token == null ? null : pendingCache.getIfPresent(token);
        if (pending == null) {
            return 0;
        }
        int used = pending.attempts.incrementAndGet();
        int remaining = Math.max(0, maxAttempts - used);
        if (remaining == 0) {
            pendingCache.invalidate(token);
        }
        return remaining;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public int pendingTtlSeconds() {
        return pendingTtlSeconds;
    }

    public void invalidate(String token) {
        if (token != null) {
            pendingCache.invalidate(token);
        }
    }

    private String hash(String value) {
        return DigestUtils.sha256Hex(value == null ? "" : value);
    }
}
