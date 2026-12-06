package com.unseenletter.controller;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.unseenletter.entity.AdminMfaFactor;
import com.unseenletter.service.AdminSessionService;
import com.unseenletter.service.AdminTokenService;
import com.unseenletter.service.MfaService;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.service.TrustedDeviceService;
import com.unseenletter.service.WebAuthnService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.Result;
import com.unseenletter.util.TotpUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台「安全配置」页使用的二次验证管理接口（需要 accessToken）。
 */
@RestController
@RequestMapping("/api/admin/mfa")
public class AdminMfaController {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int MAX_FACTORS = 5;
    private static final int RECOVERY_CODE_COUNT = 10;

    private final MfaService mfaService;
    private final WebAuthnService webAuthnService;
    private final TrustedDeviceService trustedDeviceService;
    private final AdminTokenService tokenService;
    private final AdminSessionService sessionService;
    private final OperationLogService operationLogService;

    public AdminMfaController(MfaService mfaService, WebAuthnService webAuthnService,
                              TrustedDeviceService trustedDeviceService,
                              AdminTokenService tokenService, AdminSessionService sessionService,
                              OperationLogService operationLogService) {
        this.mfaService = mfaService;
        this.webAuthnService = webAuthnService;
        this.trustedDeviceService = trustedDeviceService;
        this.tokenService = tokenService;
        this.sessionService = sessionService;
        this.operationLogService = operationLogService;
    }

    @GetMapping("/factors")
    public Result<Map<String, Object>> factors() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminMfaFactor factor : mfaService.listFactors()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", factor.getId());
            item.put("type", factor.getType());
            item.put("name", factor.getName());
            item.put("enabled", factor.getEnabled());
            item.put("lastUsedAt", factor.getLastUsedAt() == null ? null : factor.getLastUsedAt().format(TIME_FORMATTER));
            item.put("createdAt", factor.getCreatedAt() == null ? null : factor.getCreatedAt().format(TIME_FORMATTER));
            items.add(item);
        }

        Map<String, Object> data = new HashMap<>();
        data.put("factors", items);
        data.put("enabledCount", mfaService.countEnabled());
        data.put("recoveryRemaining", mfaService.countUnusedRecoveryCodes());
        return Result.success(data);
    }

    @PostMapping("/totp/init")
    public Result<Map<String, Object>> initTotp(@RequestBody(required = false) Map<String, String> body,
                                                HttpServletRequest request) {
        mfaService.cleanupStaleUnconfirmedTotp();
        if (mfaService.countEnabled() >= MAX_FACTORS) {
            return Result.error("最多添加 " + MAX_FACTORS + " 个验证因子，请先删除不用的");
        }
        String name = body == null ? null : body.get("name");
        AdminMfaFactor factor = mfaService.createTotp(name);
        String secret = factor.getSecretEnc();
        String uri = TotpUtil.otpauthUri("未见之信", "admin", secret);

        Map<String, Object> data = new HashMap<>();
        data.put("id", factor.getId());
        data.put("secret", secret);
        data.put("otpauth", uri);
        data.put("qr", qrDataUrl(uri));
        operationLogService.log("MFA_TOTP_INIT", factor.getId(), "创建 TOTP 因子待确认", IpUtil.getClientIp(request));
        return Result.success(data);
    }

    @PostMapping("/totp/confirm")
    public Result<Map<String, Object>> confirmTotp(@RequestBody(required = false) Map<String, String> body,
                                                   HttpServletRequest request,
                                                   jakarta.servlet.http.HttpServletResponse response) {
        if (body == null) {
            return Result.error("参数缺失");
        }
        Long id = parseId(body.get("id"));
        if (id == null) {
            return Result.error("参数缺失");
        }
        if (!mfaService.confirmTotp(id, body.get("code"))) {
            return Result.error(401, "验证码不正确，请确认设备时间是否准确");
        }
        operationLogService.log("MFA_TOTP_ENABLE", id, "启用 TOTP 二次验证因子", IpUtil.getClientIp(request));
        String newToken = rotateCurrentSession(response);
        return Result.success(Map.of("ok", true, "accessToken", newToken));
    }

    @PostMapping("/factors/delete")
    public Result<Map<String, Object>> deleteFactor(@RequestBody(required = false) Map<String, String> body,
                                                    HttpServletRequest request,
                                                    jakarta.servlet.http.HttpServletResponse response) {
        if (body == null) {
            return Result.error("参数缺失");
        }
        Long id = parseId(body.get("id"));
        if (id == null) {
            return Result.error("参数缺失");
        }
        AdminMfaFactor factor = mfaService.findById(id);
        if (factor == null) {
            return Result.error("因子不存在");
        }
        // 已启用的因子必须经过确认，避免会话被盗后直接摘除二次验证
        if (factor.getEnabled() != null && factor.getEnabled() == 1) {
            String code = body.get("code");
            boolean hasEnabledTotp = mfaService.countEnabledByType(AdminMfaFactor.TYPE_TOTP) > 0;
            if (hasEnabledTotp) {
                if (!mfaService.verifyTotp(code) && !mfaService.consumeRecoveryCode(code)) {
                    return Result.error(401, "验证码或恢复码不正确，请重试");
                }
            } else {
                // 仅启用通行密钥（无 TOTP）时：有恢复码则校验恢复码，无恢复码则允许显式输入 DELETE 确认
                if (mfaService.countUnusedRecoveryCodes() > 0) {
                    if (!mfaService.consumeRecoveryCode(code)) {
                        return Result.error(401, "未配置验证器，请输入一个一次性恢复码确认删除");
                    }
                } else if (!"DELETE".equalsIgnoreCase(code == null ? "" : code.trim())) {
                    return Result.error(401, "请输入 DELETE 确认删除该通行密钥");
                }
            }
        }
        mfaService.deleteFactor(id);
        operationLogService.log("MFA_FACTOR_DELETE", id, "删除二次验证因子：" + factor.getName(), IpUtil.getClientIp(request));
        String newToken = rotateCurrentSession(response);
        return Result.success(Map.of("ok", true, "accessToken", newToken));
    }

    @PostMapping("/recovery/generate")
    public Result<Map<String, Object>> generateRecovery(HttpServletRequest request) {
        List<String> codes = mfaService.regenerateRecoveryCodes(RECOVERY_CODE_COUNT);
        operationLogService.log("MFA_RECOVERY_GENERATE", null,
                "重新生成 " + RECOVERY_CODE_COUNT + " 个恢复码", IpUtil.getClientIp(request));
        Map<String, Object> data = new HashMap<>();
        data.put("codes", codes);
        data.put("remaining", mfaService.countUnusedRecoveryCodes());
        return Result.success(data);
    }

    @PostMapping("/webauthn/register/options")
    public Result<Map<String, Object>> webauthnRegisterOptions(@RequestBody(required = false) Map<String, String> body,
                                                               HttpServletRequest request) {
        mfaService.cleanupStaleUnconfirmedTotp();
        if (mfaService.countEnabled() >= MAX_FACTORS) {
            return Result.error("最多添加 " + MAX_FACTORS + " 个验证因子，请先删除不用的");
        }
        String name = body == null ? null : body.get("name");
        Map<String, Object> options = webAuthnService.startRegistration(name,
                IpUtil.getClientIp(request), request.getHeader("User-Agent"));
        return Result.success(options);
    }

    @PostMapping("/webauthn/register/verify")
    public Result<Map<String, Object>> webauthnRegisterVerify(@RequestBody(required = false) Map<String, Object> body,
                                                              HttpServletRequest request,
                                                              jakarta.servlet.http.HttpServletResponse response) {
        if (body == null) {
            return Result.error("参数缺失");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> credential = body.get("credential") instanceof Map
                ? (Map<String, Object>) body.get("credential") : null;
        if (credential == null) {
            return Result.error("参数缺失");
        }
        boolean ok = webAuthnService.finishRegistration(
                body.get("token") == null ? null : String.valueOf(body.get("token")),
                IpUtil.getClientIp(request), request.getHeader("User-Agent"), credential);
        if (!ok) {
            return Result.error(401, "通行密钥注册失败，请重试");
        }
        operationLogService.log("MFA_WEBAUTHN_ADD", null, "添加平台通行密钥", IpUtil.getClientIp(request));
        String newToken = rotateCurrentSession(response);
        return Result.success(Map.of("ok", true, "accessToken", newToken));
    }

    @GetMapping("/devices")
    public Result<Map<String, Object>> devices(HttpServletRequest request) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (com.unseenletter.entity.AdminTrustedDevice device : trustedDeviceService.list()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", device.getId());
            item.put("label", device.getUaLabel() == null || device.getUaLabel().isBlank()
                    ? "未知设备" : device.getUaLabel());
            item.put("expiresAt", device.getExpiresAt() == null ? null : device.getExpiresAt().format(TIME_FORMATTER));
            item.put("lastUsedAt", device.getLastUsedAt() == null ? null : device.getLastUsedAt().format(TIME_FORMATTER));
            item.put("createdAt", device.getCreatedAt() == null ? null : device.getCreatedAt().format(TIME_FORMATTER));
            items.add(item);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("devices", items);
        data.put("rememberEnabled", trustedDeviceService.isEnabled());
        data.put("rememberDays", trustedDeviceService.rememberDays());
        return Result.success(data);
    }

    @PostMapping("/devices/revoke")
    public Result<Map<String, Object>> revokeDevice(@RequestBody(required = false) Map<String, String> body,
                                                    HttpServletRequest request) {
        Long id = body == null ? null : parseId(body.get("id"));
        if (id == null) {
            return Result.error("参数缺失");
        }
        trustedDeviceService.revoke(id);
        operationLogService.log("MFA_TRUST_DEVICE_REVOKE", id, "撤销受信任设备", IpUtil.getClientIp(request));
        return Result.success(Map.of("ok", true));
    }

    @PostMapping("/devices/revoke-all")
    public Result<Map<String, Object>> revokeAllDevices(HttpServletRequest request,
                                                        jakarta.servlet.http.HttpServletResponse response) {
        trustedDeviceService.revokeAll(response);
        operationLogService.log("MFA_TRUST_DEVICE_REVOKE_ALL", null, "撤销全部受信任设备", IpUtil.getClientIp(request));
        return Result.success(Map.of("ok", true));
    }

    /**
     * 因子变更后：撤销其他所有设备与旧令牌，同时给当前浏览器换发新令牌（无感续期）。
     */
    private String rotateCurrentSession(jakarta.servlet.http.HttpServletResponse response) {
        tokenService.invalidateAll();
        return sessionService.issueSession(response);
    }

    private Long parseId(String value) {
        try {
            return value == null ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String qrDataUrl(String content) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 240, 240, hints);
            BufferedImage image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < matrix.getWidth(); x++) {
                for (int y = 0; y < matrix.getHeight(); y++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }
}
