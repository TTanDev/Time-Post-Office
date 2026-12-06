package com.unseenletter.util;

import jakarta.servlet.http.HttpServletRequest;

public class IpUtil {

    public static String getClientIp(HttpServletRequest request) {
        String remoteAddr = normalizeIp(request.getRemoteAddr());
        // 仅当直接连接来自本机或内网反向代理时才采信转发头，防止直连源站伪造 IP 绕过限流
        if (isTrustedProxy(remoteAddr)) {
            // 优先取 X-Forwarded-For 的最后一个合法 IP（反向代理追加的可信客户端 IP）
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isEmpty() && !"unknown".equalsIgnoreCase(forwardedFor)) {
                String[] ips = forwardedFor.split(",");
                String lastIp = normalizeIp(ips[ips.length - 1].trim());
                if (isValidIpLiteral(lastIp)) {
                    return lastIp;
                }
            }

            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isEmpty() && !"unknown".equalsIgnoreCase(realIp)) {
                String normalized = normalizeIp(realIp.trim());
                if (isValidIpLiteral(normalized)) {
                    return normalized;
                }
            }
        }

        return remoteAddr;
    }

    private static boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isEmpty()) return false;
        if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip)) {
            return true;
        }
        if (ip.startsWith("10.") || ip.startsWith("192.168.")) {
            return true;
        }
        if (ip.startsWith("172.")) {
            String[] parts = ip.split("\\.");
            if (parts.length == 4) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return false;
    }

    private static boolean isValidIpLiteral(String ip) {
        if (ip == null || ip.isEmpty() || ip.length() > 45 || "unknown".equalsIgnoreCase(ip)) {
            return false;
        }
        for (int i = 0; i < ip.length(); i++) {
            char c = ip.charAt(i);
            boolean ok = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F')
                    || c == '.' || c == ':';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeIp(String ip) {
        if (ip == null) return "unknown";
        if (ip.startsWith("::ffff:")) {
            return ip.substring(7);
        }
        return ip;
    }
}
