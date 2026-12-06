package com.unseenletter.service;

import com.unseenletter.util.IpUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 管理员登录成功的统一记账入口。
 * 只有在"登录态真正签发、即将进入后台"时才调用：写登录日志、发提醒邮件、写操作日志。
 * 待二次验证阶段（admin_mfa）不调用，因此不会提前发邮件。
 */
@Service
public class AdminLoginAuditService {

    private static final Logger logger = LoggerFactory.getLogger(AdminLoginAuditService.class);

    public static final String METHOD_NONE = "未启用二次验证";
    public static final String METHOD_TOTP = "身份验证器";
    public static final String METHOD_WEBAUTHN = "通行密钥";
    public static final String METHOD_RECOVERY = "恢复码";
    public static final String METHOD_TRUSTED_DEVICE = "受信任设备";

    private final AdminLoginLogService loginLogService;
    private final LoginAlertService loginAlertService;
    private final OperationLogService operationLogService;

    public AdminLoginAuditService(AdminLoginLogService loginLogService,
                                  LoginAlertService loginAlertService,
                                  OperationLogService operationLogService) {
        this.loginLogService = loginLogService;
        this.loginAlertService = loginAlertService;
        this.operationLogService = operationLogService;
    }

    /**
     * @param method 本次登录实际使用的验证方式，用于邮件与操作日志
     */
    public void recordSuccess(HttpServletRequest request, String method) {
        String ip = IpUtil.getClientIp(request);
        String userAgent = request.getHeader("User-Agent");
        String resolved = method == null || method.isBlank() ? METHOD_NONE : method;

        loginLogService.save(ip, userAgent);
        loginAlertService.sendLoginAlert(ip, resolved);
        operationLogService.log(METHOD_NONE.equals(resolved) ? "ADMIN_LOGIN" : "ADMIN_LOGIN_MFA",
                null, "登录后台（验证方式：" + resolved + "）", ip);
        logger.info("Admin login success: ip={}, method={}", ip, resolved);
    }
}
