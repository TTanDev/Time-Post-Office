package com.unseenletter.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

@Service
public class AdminTokenService {

    private static final long ACCESS_TTL_MINUTES = 120;
    private static final long REFRESH_TTL_DAYS = 7;
    private static final SecureRandom RANDOM = new SecureRandom();

    // token -> true (opaque, no embedded info)
    private final Cache<String, Boolean> accessTokens = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(ACCESS_TTL_MINUTES, TimeUnit.MINUTES)
            .build();

    private final Cache<String, Boolean> refreshTokens = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(REFRESH_TTL_DAYS, TimeUnit.DAYS)
            .build();

    private final Cache<String, Boolean> pageTokens = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(REFRESH_TTL_DAYS, TimeUnit.DAYS)
            .build();

    // refreshToken -> accessToken 映射，用于 rotate 时失效旧 accessToken
    private final Cache<String, String> refreshToAccess = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(REFRESH_TTL_DAYS, TimeUnit.DAYS)
            .build();

    /**
     * 生成 token 对（accessToken + refreshToken），并记录映射关系
     */
    public String[] generateTokenPair() {
        String accessToken = generateOpaqueToken();
        String refreshToken = generateOpaqueToken();
        accessTokens.put(accessToken, true);
        refreshTokens.put(refreshToken, true);
        refreshToAccess.put(refreshToken, accessToken);
        return new String[]{accessToken, refreshToken};
    }

    public boolean validateAccessToken(String token) {
        return token != null && Boolean.TRUE.equals(accessTokens.getIfPresent(token));
    }

    public boolean validateRefreshToken(String token) {
        return token != null && Boolean.TRUE.equals(refreshTokens.getIfPresent(token));
    }

    public String generatePageToken() {
        String pageToken = generateOpaqueToken();
        pageTokens.put(pageToken, true);
        return pageToken;
    }

    public boolean validatePageToken(String token) {
        return token != null && Boolean.TRUE.equals(pageTokens.getIfPresent(token));
    }

    public void invalidateAccessToken(String token) {
        if (token != null) accessTokens.invalidate(token);
    }

    public void invalidateRefreshToken(String token) {
        if (token != null) refreshTokens.invalidate(token);
    }

    public void invalidatePageToken(String token) {
        if (token != null) pageTokens.invalidate(token);
    }

    /**
     * 使所有会话立即失效：用于安全因子变更后强制重新登录。
     */
    public void invalidateAll() {
        accessTokens.invalidateAll();
        refreshTokens.invalidateAll();
        pageTokens.invalidateAll();
        refreshToAccess.invalidateAll();
    }

    /**
     * Rotate: 失效旧 refresh token 及其关联的 access token，生成新 token 对
     */
    public String[] rotate(String oldRefreshToken) {
        // 失效旧 access token
        String oldAccessToken = refreshToAccess.getIfPresent(oldRefreshToken);
        if (oldAccessToken != null) {
            accessTokens.invalidate(oldAccessToken);
            refreshToAccess.invalidate(oldRefreshToken);
        }
        // 失效旧 refresh token
        refreshTokens.invalidate(oldRefreshToken);
        // 生成新 token 对
        return generateTokenPair();
    }

    private String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
