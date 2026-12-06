package com.unseenletter.util;

import org.apache.commons.codec.binary.Base32;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * RFC 6238 TOTP 实现（SHA1 / 6 位 / 30 秒），兼容微软 Authenticator、Apple 密码、1Password 等。
 * 不依赖第三方认证库，避免引入停更组件。
 */
public final class TotpUtil {

    private static final int DIGITS = 6;
    private static final int PERIOD = 30;
    private static final int SECRET_BYTES = 20;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base32 BASE32 = new Base32();

    private TotpUtil() {
    }

    /** 生成 160bit 随机密钥，Base32 编码（无填充） */
    public static String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return BASE32.encodeToString(bytes).replace("=", "");
    }

    public static long currentStep() {
        return System.currentTimeMillis() / 1000L / PERIOD;
    }

    /**
     * 校验验证码。
     *
     * @param secret         Base32 密钥
     * @param code           用户输入的 6 位码
     * @param window         允许的时间步偏移（1 表示 ±30 秒）
     * @param minStepExclusive 已使用过的时间步；返回值必须大于它，用于防重放
     * @return 匹配的时间步；不匹配返回 -1
     */
    public static long verifyStep(String secret, String code, int window, long minStepExclusive) {
        if (secret == null || code == null) {
            return -1;
        }
        String normalized = code.replaceAll("\\D", "");
        if (normalized.length() != DIGITS) {
            return -1;
        }
        long now = currentStep();
        for (int offset = -window; offset <= window; offset++) {
            long step = now + offset;
            if (step <= minStepExclusive) {
                continue;
            }
            String expected = generateCode(secret, step);
            if (expected != null && MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    normalized.getBytes(StandardCharsets.UTF_8))) {
                return step;
            }
        }
        return -1;
    }

    /** 按指定时间步生成 6 位码 */
    public static String generateCode(String secret, long step) {
        try {
            byte[] key = BASE32.decode(secret);
            byte[] data = new byte[8];
            long value = step;
            for (int i = 7; i >= 0; i--) {
                data[i] = (byte) (value & 0xFF);
                value >>>= 8;
            }
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (Exception e) {
            return null;
        }
    }

    /** 生成 otpauth:// URI，供 Authenticator 扫码 */
    public static String otpauthUri(String issuer, String account, String secret) {
        String label = urlEncode(issuer) + ":" + urlEncode(account);
        return "otpauth://totp/" + label
                + "?secret=" + secret
                + "&issuer=" + urlEncode(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD;
    }

    /** 生成 10 位恢复码，形如 A1B2C-3D4E5 */
    public static String generateRecoveryCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == 5) {
                sb.append('-');
            }
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
