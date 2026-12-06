package com.unseenletter.service;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;

/**
 * 管理员会话 Cookie 的统一签发/清理入口。
 * admin_rt + admin_pg 是正式登录态；admin_mfa 只是二次验证的短期通行证，换不到 accessToken。
 */
@Service
public class AdminSessionService {

    public static final String REFRESH_COOKIE = "admin_rt";
    public static final String PAGE_COOKIE = "admin_pg";
    public static final String MFA_COOKIE = "admin_mfa";

    private static final int SESSION_MAX_AGE = 7 * 24 * 3600;

    private final AdminTokenService tokenService;

    public AdminSessionService(AdminTokenService tokenService) {
        this.tokenService = tokenService;
    }

    /** 正式登录态：refresh token + 页面门禁 token，返回配套的 accessToken */
    public String issueSession(HttpServletResponse response) {
        String[] pair = tokenService.generateTokenPair();
        response.addCookie(build(REFRESH_COOKIE, pair[1], SESSION_MAX_AGE));
        response.addCookie(build(PAGE_COOKIE, tokenService.generatePageToken(), SESSION_MAX_AGE));
        return pair[0];
    }

    public void clearSession(HttpServletResponse response) {
        response.addCookie(build(REFRESH_COOKIE, "", 0));
        response.addCookie(build(PAGE_COOKIE, "", 0));
    }

    public void setMfaCookie(HttpServletResponse response, String token, int maxAge) {
        response.addCookie(build(MFA_COOKIE, token, maxAge));
    }

    public void clearMfaCookie(HttpServletResponse response) {
        response.addCookie(build(MFA_COOKIE, "", 0));
    }

    public static String cookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null) {
            return null;
        }
        for (Cookie cookie : request.getCookies()) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private Cookie build(String name, String value, int maxAge) {
        Cookie cookie = new Cookie(name, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/");
        cookie.setMaxAge(maxAge);
        cookie.setAttribute("SameSite", "Lax");
        return cookie;
    }
}
