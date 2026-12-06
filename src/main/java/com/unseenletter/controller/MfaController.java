package com.unseenletter.controller;

import com.unseenletter.entity.AdminMfaFactor;
import com.unseenletter.service.AdminLoginAuditService;
import com.unseenletter.service.AdminSessionService;
import com.unseenletter.service.MfaGateService;
import com.unseenletter.service.MfaService;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.service.TrustedDeviceService;
import com.unseenletter.service.WebAuthnService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 二次验证接口：只认 admin_mfa 临时凭证，不认 accessToken。
 * 未授权时统一返回 404 页面，不暴露接口存在。
 */
@RestController
@RequestMapping("/api/mfa")
public class MfaController {

    private static final Logger logger = LoggerFactory.getLogger(MfaController.class);

    private final MfaGateService gateService;
    private final MfaService mfaService;
    private final WebAuthnService webAuthnService;
    private final TrustedDeviceService trustedDeviceService;
    private final AdminSessionService sessionService;
    private final AdminLoginAuditService loginAuditService;
    private final OperationLogService operationLogService;

    public MfaController(MfaGateService gateService,
                         MfaService mfaService,
                         WebAuthnService webAuthnService,
                         TrustedDeviceService trustedDeviceService,
                         AdminSessionService sessionService,
                         AdminLoginAuditService loginAuditService,
                         OperationLogService operationLogService) {
        this.gateService = gateService;
        this.mfaService = mfaService;
        this.webAuthnService = webAuthnService;
        this.trustedDeviceService = trustedDeviceService;
        this.sessionService = sessionService;
        this.loginAuditService = loginAuditService;
        this.operationLogService = operationLogService;
    }

    @GetMapping("/status")
    public Result<Map<String, Object>> status(HttpServletRequest request, HttpServletResponse response) {
        MfaGateService.Pending pending = pending(request);
        if (pending == null) {
            notFound(response);
            return null;
        }

        boolean hasTotp = false;
        boolean hasWebAuthn = false;
        List<Map<String, Object>> factors = new ArrayList<>();
        for (AdminMfaFactor factor : mfaService.listFactors()) {
            if (factor.getEnabled() == null || factor.getEnabled() != 1) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", factor.getId());
            item.put("type", factor.getType());
            item.put("name", factor.getName());
            factors.add(item);
            if (AdminMfaFactor.TYPE_TOTP.equals(factor.getType())) {
                hasTotp = true;
            }
            if (AdminMfaFactor.TYPE_WEBAUTHN.equals(factor.getType())) {
                hasWebAuthn = true;
            }
        }

        Map<String, Object> data = new HashMap<>();
        data.put("factors", factors);
        data.put("hasTotp", hasTotp);
        data.put("hasWebAuthn", hasWebAuthn);
        data.put("recoveryRemaining", mfaService.countUnusedRecoveryCodes());
        data.put("maxAttempts", gateService.maxAttempts());
        data.put("attemptsUsed", pending.attempts());
        data.put("rememberEnabled", trustedDeviceService.isEnabled());
        data.put("rememberDays", trustedDeviceService.rememberDays());
        data.put("expiresIn", Math.max(0, gateService.pendingTtlSeconds()
                - (System.currentTimeMillis() - pending.createdAt()) / 1000));
        return Result.success(data);
    }

    @PostMapping("/totp/verify")
    public Result<Map<String, Object>> verifyTotp(@RequestBody(required = false) Map<String, String> body,
                                                  HttpServletRequest request,
                                                  HttpServletResponse response) {
        String token = AdminSessionService.cookie(request, AdminSessionService.MFA_COOKIE);
        MfaGateService.Pending pending = pending(request);
        if (pending == null) {
            notFound(response);
            return null;
        }

        String code = body == null ? null : body.get("code");
        if (mfaService.verifyTotp(code)) {
            completeLogin(request, response, token, remember(body), AdminLoginAuditService.METHOD_TOTP);
            return Result.success(Map.of("ok", true));
        }
        return failed(request, response, token, "验证码不正确", "MFA_TOTP_FAILED");
    }

    @PostMapping("/recovery/verify")
    public Result<Map<String, Object>> verifyRecovery(@RequestBody(required = false) Map<String, String> body,
                                                      HttpServletRequest request,
                                                      HttpServletResponse response) {
        String token = AdminSessionService.cookie(request, AdminSessionService.MFA_COOKIE);
        MfaGateService.Pending pending = pending(request);
        if (pending == null) {
            notFound(response);
            return null;
        }

        String code = body == null ? null : body.get("code");
        if (mfaService.consumeRecoveryCode(code)) {
            operationLogService.log("MFA_RECOVERY_USED", null, "使用恢复码登录后台", clientIp(request));
            completeLogin(request, response, token, remember(body), AdminLoginAuditService.METHOD_RECOVERY);
            return Result.success(Map.of("ok", true));
        }
        return failed(request, response, token, "恢复码无效", "MFA_RECOVERY_FAILED");
    }

    @PostMapping("/webauthn/options")
    public Result<Map<String, Object>> webauthnOptions(HttpServletRequest request, HttpServletResponse response) {
        MfaGateService.Pending pending = pending(request);
        if (pending == null) {
            notFound(response);
            return null;
        }
        Map<String, Object> options = webAuthnService.startAssertion(clientIp(request), request.getHeader("User-Agent"));
        if (options == null) {
            return Result.error("尚未注册通行密钥");
        }
        return Result.success(options);
    }

    @PostMapping("/webauthn/verify")
    public Result<Map<String, Object>> webauthnVerify(@RequestBody(required = false) Map<String, Object> body,
                                                      HttpServletRequest request,
                                                      HttpServletResponse response) {
        String token = AdminSessionService.cookie(request, AdminSessionService.MFA_COOKIE);
        MfaGateService.Pending pending = pending(request);
        if (pending == null) {
            notFound(response);
            return null;
        }
        if (body == null) {
            return Result.error("参数缺失");
        }
        Map<String, Object> credential = asMap(body.get("credential"));
        boolean ok = webAuthnService.finishAssertion(
                body.get("token") == null ? null : String.valueOf(body.get("token")),
                clientIp(request), request.getHeader("User-Agent"), credential == null ? Map.of() : credential);
        if (ok) {
            completeLogin(request, response, token, remember(body), AdminLoginAuditService.METHOD_WEBAUTHN);
            return Result.success(Map.of("ok", true));
        }
        return failed(request, response, token, "通行密钥验证失败", "MFA_WEBAUTHN_FAILED");
    }

    private Result<Map<String, Object>> failed(HttpServletRequest request, HttpServletResponse response, String token, String message, String logType) {
        int remaining = gateService.registerFailure(token);
        if (remaining <= 0) {
            sessionService.clearMfaCookie(response);
            operationLogService.log(logType, null, "二次验证失败次数超限，凭证作废", clientIp(request));
            return Result.error(429, "验证失败次数过多，请重新输入凭证码");
        }
        return Result.error(401, message + "，还可尝试 " + remaining + " 次");
    }

    private void completeLogin(HttpServletRequest request, HttpServletResponse response,
                               String token, boolean remember, String method) {
        sessionService.issueSession(response);
        sessionService.clearMfaCookie(response);
        gateService.invalidate(token);

        String ip = clientIp(request);
        String userAgent = request.getHeader("User-Agent");
        if (remember && trustedDeviceService.isEnabled()) {
            trustedDeviceService.create(response, userAgent);
            operationLogService.log("MFA_TRUST_DEVICE", null,
                    "记住此设备 " + trustedDeviceService.rememberDays() + " 天", ip);
        }
        loginAuditService.recordSuccess(request, method);
    }

    private MfaGateService.Pending pending(HttpServletRequest request) {
        if (!gateService.isEnabled() || !gateService.isMfaRequired()) {
            return null;
        }
        String token = AdminSessionService.cookie(request, AdminSessionService.MFA_COOKIE);
        return gateService.find(token, clientIp(request), request.getHeader("User-Agent"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    private boolean remember(Map<?, ?> body) {
        Object value = body == null ? null : body.get("remember");
        return value instanceof Boolean ? (Boolean) value : "true".equals(String.valueOf(value));
    }

    private String clientIp(HttpServletRequest request) {
        return IpUtil.getClientIp(request);
    }

    /** 与任意不存在的路径保持一致的 404 响应，不暴露接口存在 */
    private void notFound(HttpServletResponse response) {
        try {
            response.sendError(404);
        } catch (Exception e) {
            logger.debug("send 404 failed: {}", e.getMessage());
        }
    }
}
