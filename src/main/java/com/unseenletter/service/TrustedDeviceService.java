package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.AdminTrustedDevice;
import com.unseenletter.mapper.AdminTrustedDeviceMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

/**
 * 受信任设备：勾选"记住此设备"后，30 天内只用凭证码即可进入，不再要求二次验证。
 * 默认关闭（admin.mfa.remember-device-enabled=false）。
 */
@Service
public class TrustedDeviceService {

    public static final String DEVICE_COOKIE = "admin_dv";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AdminTrustedDeviceMapper mapper;

    @Value("${admin.mfa.remember-device-enabled:false}")
    private boolean enabled;

    @Value("${admin.mfa.remember-days:30}")
    private int rememberDays;

    public TrustedDeviceService(AdminTrustedDeviceMapper mapper) {
        this.mapper = mapper;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int rememberDays() {
        return rememberDays;
    }

    /** 生成设备令牌：返回明文（写 Cookie），库里只存 SHA-256 */
    public String create(HttpServletResponse response, String userAgent) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        AdminTrustedDevice device = new AdminTrustedDevice();
        device.setTokenHash(sha256(token));
        device.setUaHash(sha256(userAgent == null ? "" : userAgent));
        device.setUaLabel(describeUserAgent(userAgent));
        device.setExpiresAt(LocalDateTime.now().plusDays(rememberDays));
        device.setCreatedAt(LocalDateTime.now());
        mapper.insert(device);

        jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie(DEVICE_COOKIE, token);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/");
        cookie.setMaxAge(rememberDays * 24 * 3600);
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
        return token;
    }

    /** 校验设备令牌是否有效（未过期、UA 一致），有效则刷新最近使用时间 */
    public boolean isValid(HttpServletRequest request, String userAgent) {
        if (!enabled) {
            return false;
        }
        String token = AdminSessionService.cookie(request, DEVICE_COOKIE);
        if (token == null || token.isBlank()) {
            return false;
        }
        LambdaQueryWrapper<AdminTrustedDevice> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminTrustedDevice::getTokenHash, sha256(token));
        AdminTrustedDevice device = mapper.selectOne(wrapper);
        if (device == null) {
            return false;
        }
        if (device.getExpiresAt() == null || device.getExpiresAt().isBefore(LocalDateTime.now())) {
            mapper.deleteById(device.getId());
            return false;
        }
        if (device.getUaHash() != null && !device.getUaHash().equals(sha256(userAgent == null ? "" : userAgent))) {
            return false;
        }
        device.setLastUsedAt(LocalDateTime.now());
        mapper.updateById(device);
        return true;
    }

    public void revokeAll(HttpServletResponse response) {
        mapper.delete(null);
        clearCookie(response);
    }

    public boolean revoke(Long id) {
        if (id == null) {
            return false;
        }
        return mapper.deleteById(id) > 0;
    }

    public void clearCookie(HttpServletResponse response) {
        jakarta.servlet.http.Cookie cookie = new jakarta.servlet.http.Cookie(DEVICE_COOKIE, "");
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/");
        cookie.setMaxAge(0);
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }

    public List<AdminTrustedDevice> list() {
        LambdaQueryWrapper<AdminTrustedDevice> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByDesc(AdminTrustedDevice::getId);
        return mapper.selectList(wrapper);
    }

    public long count() {
        LambdaQueryWrapper<AdminTrustedDevice> wrapper = new LambdaQueryWrapper<>();
        wrapper.gt(AdminTrustedDevice::getExpiresAt, LocalDateTime.now());
        Long value = mapper.selectCount(wrapper);
        return value == null ? 0 : value;
    }

    /**
     * 浏览器不允许读取真实设备名，只能从 UA 推断平台与浏览器，
     * 例如「macOS · Safari」「iPhone · 微信」。
     */
    static String describeUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "未知设备";
        }
        String os;
        if (userAgent.contains("iPhone")) {
            os = "iPhone";
        } else if (userAgent.contains("iPad")) {
            os = "iPad";
        } else if (userAgent.contains("Android")) {
            os = "Android";
        } else if (userAgent.contains("Macintosh") || userAgent.contains("Mac OS X")) {
            os = "macOS";
        } else if (userAgent.contains("Windows")) {
            os = "Windows";
        } else if (userAgent.contains("Linux")) {
            os = "Linux";
        } else {
            os = "未知平台";
        }
        String browser;
        if (userAgent.contains("MicroMessenger")) {
            browser = "微信";
        } else if (userAgent.contains("Edg/")) {
            browser = "Edge";
        } else if (userAgent.contains("OPR/")) {
            browser = "Opera";
        } else if (userAgent.contains("CriOS")) {
            browser = "Chrome";
        } else if (userAgent.contains("FxiOS")) {
            browser = "Firefox";
        } else if (userAgent.contains("Firefox")) {
            browser = "Firefox";
        } else if (userAgent.contains("Chrome")) {
            browser = "Chrome";
        } else if (userAgent.contains("Safari")) {
            browser = "Safari";
        } else {
            browser = "浏览器";
        }
        return os + " · " + browser;
    }

    private static String sha256(String value) {
        return DigestUtils.sha256Hex(value);
    }
}
