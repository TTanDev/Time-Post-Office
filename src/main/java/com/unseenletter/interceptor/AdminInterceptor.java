package com.unseenletter.interceptor;

import com.unseenletter.service.AdminTokenService;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class AdminInterceptor implements HandlerInterceptor {

    private static final String REFRESH_COOKIE = "admin_rt";

    private final AdminTokenService tokenService;

    public AdminInterceptor(AdminTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String accessToken = request.getHeader("Admin-Token");

        // accessToken 有效，放行
        if (accessToken != null && tokenService.validateAccessToken(accessToken)) {
            return true;
        }

        // accessToken 无效，检查 refreshToken
        String refreshToken = extractRefreshCookie(request);
        if (refreshToken != null && tokenService.validateRefreshToken(refreshToken)) {
            // refreshToken 有效但 accessToken 过期，返回 401 触发前端 refresh
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/json;charset=UTF-8");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.getWriter().write("{\"code\":401,\"message\":\"accessToken expired or invalid\",\"data\":null}");
            return false;
        }

        // 两者均无效，返回 404
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        RequestDispatcher rd = request.getRequestDispatcher("/404.html");
        rd.forward(request, response);
        return false;
    }

    private String extractRefreshCookie(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        for (Cookie c : request.getCookies()) {
            if (REFRESH_COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }
}
