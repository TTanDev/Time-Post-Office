package com.unseenletter.util;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 统一的 404 响应：状态码、缓存头、页面与"任意不存在的路径"保持一致，
 * 避免通过响应特征判断出 /admin 等受保护路径的存在。
 */
public final class NotFoundResponse {

    private NotFoundResponse() {
    }

    public static void applyCacheHeaders(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, private, max-age=0");
        response.setHeader("Pragma", "no-cache");
        response.setHeader("Expires", "0");
    }

    public static void send(HttpServletRequest request, HttpServletResponse response) {
        try {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            applyCacheHeaders(response);
            RequestDispatcher dispatcher = request.getRequestDispatcher("/404.html");
            dispatcher.forward(request, response);
        } catch (Exception ignored) {
            // 响应已提交时忽略
        }
    }
}
