package com.unseenletter.controller;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.unseenletter.service.AdminLoginAuditService;
import com.unseenletter.service.AdminSessionService;
import com.unseenletter.service.MfaGateService;
import com.unseenletter.service.TrustedDeviceService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.NotFoundResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Controller
public class AdminEntryController {

    private final AdminSessionService sessionService;
    private final AdminLoginAuditService loginAuditService;
    private final MfaGateService mfaGateService;
    private final TrustedDeviceService trustedDeviceService;

    @Value("${admin.key}")
    private String adminKey;

    @Value("${site.domain}")
    private String siteDomain;

    private Cache<String, Boolean> ticketCache;

    public AdminEntryController(AdminSessionService sessionService,
                                AdminLoginAuditService loginAuditService,
                                MfaGateService mfaGateService,
                                TrustedDeviceService trustedDeviceService) {
        this.sessionService = sessionService;
        this.loginAuditService = loginAuditService;
        this.mfaGateService = mfaGateService;
        this.trustedDeviceService = trustedDeviceService;
    }

    @PostConstruct
    public void init() {
        if (siteDomain == null || siteDomain.isBlank()) {
            throw new IllegalStateException("site.domain 未配置，无法生成管理后台跳转地址");
        }
        if (siteDomain.startsWith("http://") || siteDomain.startsWith("https://")) {
            throw new IllegalStateException("site.domain 只填域名，例如 example.com，不要带协议");
        }
        this.ticketCache = Caffeine.newBuilder()
                .maximumSize(100)
                .expireAfterWrite(30, TimeUnit.SECONDS)
                .build();
    }

    /**
     * 生成一次性跳转凭证
     */
    public String generateTicket() {
        String ticket = UUID.randomUUID().toString();
        ticketCache.put(ticket, true);
        return ticket;
    }

    /**
     * 校验是否为管理员密钥
     */
    public boolean isAdminKey(String key) {
        if (key == null) return false;
        return MessageDigest.isEqual(
                adminKey.getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 一次性凭证跳转入口：/a?t=UUID
     * 校验凭证有效 → 有二次验证因子时先进入验证页，否则直接下发登录态
     */
    @GetMapping("/a")
    public void entry(@RequestParam(value = "t", required = false) String ticket,
                      HttpServletRequest request,
                      HttpServletResponse response) throws Exception {
        if (ticket == null || ticket.isEmpty() || ticketCache.getIfPresent(ticket) == null) {
            NotFoundResponse.send(request, response);
            return;
        }

        ticketCache.invalidate(ticket);

        String clientIp = IpUtil.getClientIp(request);
        String userAgent = request.getHeader("User-Agent");

        if (mfaGateService.isMfaRequired()) {
            // 受信任设备（30 天免二次验证）直接放行，仍需凭证码
            if (trustedDeviceService.isValid(request, userAgent)) {
                sessionService.issueSession(response);
                loginAuditService.recordSuccess(request, AdminLoginAuditService.METHOD_TRUSTED_DEVICE);
                response.sendRedirect(buildRedirectUrl("/admin"));
                return;
            }
            String pending = mfaGateService.createPending(clientIp, userAgent);
            sessionService.setMfaCookie(response, pending, mfaGateService.pendingTtlSeconds());
            response.sendRedirect(buildRedirectUrl("/admin/verify"));
            return;
        }

        sessionService.issueSession(response);
        loginAuditService.recordSuccess(request, AdminLoginAuditService.METHOD_NONE);
        response.sendRedirect(buildRedirectUrl("/admin"));
    }

    private String buildRedirectUrl(String path) {
        // 只信任配置里的域名，不读 Host header，避免 open redirect
        return "https://" + siteDomain + path;
    }
}
