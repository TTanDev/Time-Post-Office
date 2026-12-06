package com.unseenletter.config;

import com.unseenletter.service.AdminSessionService;
import com.unseenletter.service.AdminTokenService;
import com.unseenletter.service.MfaGateService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.NotFoundResponse;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 管理页门禁。
 * 未通过校验时返回与"任意不存在路径"一致的 404（状态码、缓存头、页面都相同），
 * 不暴露后台路径，也不暴露二次验证页的存在。
 */
@Component
@Order(2)
public class AdminPageFilter implements Filter {

    private static final String VERIFY_PATH = "/admin/verify";
    /** 验证页的静态文件路径也要保护，否则可绕过 /admin/verify 直接访问 */
    private static final String VERIFY_FILE = "/verify.html";

    private final AdminTokenService tokenService;
    private final MfaGateService mfaGateService;

    public AdminPageFilter(AdminTokenService tokenService, MfaGateService mfaGateService) {
        this.tokenService = tokenService;
        this.mfaGateService = mfaGateService;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        String rawUri = normalizePath(req.getRequestURI());
        String servletPath = normalizePath(req.getServletPath());

        if (isVerifyPage(rawUri) || isVerifyPage(servletPath)) {
            if (!hasValidPending(req)) {
                NotFoundResponse.send(req, resp);
                return;
            }
            NotFoundResponse.applyCacheHeaders(resp);
            chain.doFilter(request, response);
            return;
        }

        if (isProtectedAdminPage(rawUri) || isProtectedAdminPage(servletPath)) {
            if (!hasValidSession(req)) {
                NotFoundResponse.send(req, resp);
                return;
            }
            NotFoundResponse.applyCacheHeaders(resp);
        }

        chain.doFilter(request, response);
    }

    private String normalizePath(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        String normalized = path;
        try {
            normalized = URLDecoder.decode(normalized.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // 非法百分号编码时保留原串继续做路径规范化
        }
        // 剥离 matrix 参数（如 /admin.html;x=1）
        normalized = normalized.replaceAll(";[^/]*", "");
        // 折叠连续斜杠（如 //admin.html）
        normalized = normalized.replaceAll("/+", "/");
        // 去除 /./ 段
        while (normalized.contains("/./")) {
            normalized = normalized.replace("/./", "/");
        }
        if (normalized.endsWith("/.")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized.toLowerCase(Locale.ROOT);
    }

    private boolean isVerifyPage(String path) {
        return path.equals(VERIFY_PATH) || path.equals(VERIFY_PATH + "/") || path.equals(VERIFY_FILE);
    }

    private boolean isProtectedAdminPage(String path) {
        if (path.equals("/admin") || path.equals("/admin/") || path.startsWith("/admin/")) {
            return true;
        }
        return path.equals("/admin.html");
    }

    private boolean hasValidSession(HttpServletRequest request) {
        String refreshToken = AdminSessionService.cookie(request, AdminSessionService.REFRESH_COOKIE);
        String pageToken = AdminSessionService.cookie(request, AdminSessionService.PAGE_COOKIE);
        return refreshToken != null && tokenService.validateRefreshToken(refreshToken)
                && pageToken != null && tokenService.validatePageToken(pageToken);
    }

    private boolean hasValidPending(HttpServletRequest request) {
        if (!mfaGateService.isEnabled()) {
            return false;
        }
        String token = AdminSessionService.cookie(request, AdminSessionService.MFA_COOKIE);
        return mfaGateService.find(token, IpUtil.getClientIp(request), request.getHeader("User-Agent")) != null;
    }
}
