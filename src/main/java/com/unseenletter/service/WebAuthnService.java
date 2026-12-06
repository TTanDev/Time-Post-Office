package com.unseenletter.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.unseenletter.entity.AdminMfaFactor;
import com.unseenletter.mapper.AdminMfaFactorMapper;
import com.unseenletter.util.Cbor;
import jakarta.annotation.PostConstruct;
import org.apache.commons.codec.digest.DigestUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * WebAuthn（通行密钥）服务端实现，仅支持平台认证器常用的 ES256。
 * 不引入第三方 WebAuthn 库：注册校验 attestationObject、认证校验断言签名。
 */
@Service
public class WebAuthnService {

    private static final Logger logger = LoggerFactory.getLogger(WebAuthnService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int TIMEOUT_MS = 60000;
    private static final long CHALLENGE_TTL_SECONDS = 300;

    private final AdminMfaFactorMapper factorMapper;

    @Value("${site.domain}")
    private String siteDomain;

    private Cache<String, Challenge> challenges;

    public WebAuthnService(AdminMfaFactorMapper factorMapper) {
        this.factorMapper = factorMapper;
    }

    private record Challenge(String value, String kind, String ip, String uaHash, String name, long createdAt) {
    }

    @PostConstruct
    public void init() {
        challenges = Caffeine.newBuilder()
                .maximumSize(200)
                .expireAfterWrite(CHALLENGE_TTL_SECONDS, TimeUnit.SECONDS)
                .build();
    }

    /** 注册第一步：返回浏览器需要的 PublicKeyCredentialCreationOptions */
    public Map<String, Object> startRegistration(String name, String ip, String userAgent) {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String challenge = b64(random);
        String token = newToken();
        challenges.put(token, new Challenge(challenge, "register", ip, hash(userAgent), name, System.currentTimeMillis()));

        Map<String, Object> rp = new LinkedHashMap<>();
        rp.put("id", rpId());
        rp.put("name", "未见之信");

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", b64(DigestUtils.sha256("unseen-letter-admin:" + rpId())));
        user.put("name", "admin");
        user.put("displayName", "管理员");

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "public-key");
        params.put("alg", -7);

        Map<String, Object> selection = new LinkedHashMap<>();
        selection.put("authenticatorAttachment", "platform");
        selection.put("userVerification", "required");
        selection.put("residentKey", "preferred");
        selection.put("requireResidentKey", false);

        List<Map<String, Object>> exclude = new ArrayList<>();
        for (AdminMfaFactor factor : listWebAuthnFactors()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", "public-key");
            item.put("id", factor.getCredentialId());
            if (factor.getTransports() != null && !factor.getTransports().isBlank()) {
                item.put("transports", List.of(factor.getTransports().split(",")));
            }
            exclude.add(item);
        }

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("challenge", challenge);
        options.put("rp", rp);
        options.put("user", user);
        options.put("pubKeyCredParams", List.of(params));
        options.put("timeout", TIMEOUT_MS);
        options.put("attestation", "none");
        options.put("authenticatorSelection", selection);
        if (!exclude.isEmpty()) {
            options.put("excludeCredentials", exclude);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("publicKey", options);
        return result;
    }

    /** 注册第二步：校验 attestationObject 并保存凭据 */
    public boolean finishRegistration(String token, String ip, String userAgent, Map<String, Object> credential) {
        Challenge challenge = take(context(token, "register", ip, userAgent));
        if (challenge == null) {
            logger.warn("WebAuthn registration: challenge not found or expired");
            return false;
        }
        try {
            byte[] clientDataJson = b64d(str(credential, "clientDataJSON"));
            byte[] attestationObject = b64d(str(credential, "attestationObject"));

            if (!verifyClientData(clientDataJson, "webauthn.create", challenge.value())) {
                return false;
            }

            Object parsed = Cbor.decode(attestationObject);
            if (!(parsed instanceof Map<?, ?> attMap)) {
                return false;
            }
            Object fmt = attMap.get("fmt");
            if (fmt != null && !"none".equals(fmt) && !"packed".equals(fmt) && !"apple".equals(fmt)) {
                logger.warn("WebAuthn registration: unsupported attestation format {}", fmt);
                return false;
            }
            byte[] authData = (byte[]) attMap.get("authData");
            if (authData == null) {
                return false;
            }

            // rpIdHash | flags | signCount | aaguid | credIdLen | credId | COSE key
            if (authData.length < 37) {
                return false;
            }
            byte[] rpIdHash = slice(authData, 0, 32);
            if (!MessageDigest.isEqual(rpIdHash, DigestUtils.sha256(rpId()))) {
                logger.warn("WebAuthn registration: rpIdHash mismatch");
                return false;
            }
            int flags = authData[32] & 0xFF;
            boolean userPresent = (flags & 0x01) != 0;
            boolean userVerified = (flags & 0x04) != 0;
            boolean attestedData = (flags & 0x40) != 0;
            if (!userPresent || !userVerified || !attestedData) {
                logger.warn("WebAuthn registration: flags invalid up={} uv={} at={}", userPresent, userVerified, attestedData);
                return false;
            }

            int offset = 37;
            byte[] aaguid = slice(authData, offset, 16);
            offset += 16;
            int credIdLen = ((authData[offset] & 0xFF) << 8) | (authData[offset + 1] & 0xFF);
            offset += 2;
            byte[] credId = slice(authData, offset, credIdLen);
            offset += credIdLen;
            byte[] coseKey = slice(authData, offset, authData.length - offset);

            if (!isEs256(coseKey)) {
                logger.warn("WebAuthn registration: only ES256 platform credentials are accepted");
                return false;
            }

            AdminMfaFactor factor = new AdminMfaFactor();
            factor.setType(AdminMfaFactor.TYPE_WEBAUTHN);
            factor.setName(challenge.name() == null || challenge.name().isBlank() ? "平台通行密钥" : challenge.name().trim());
            factor.setCredentialId(b64(credId));
            factor.setPublicKey(b64(coseKey));
            factor.setSignCount(0L);
            factor.setAaguid(hex(aaguid));
            factor.setTransports("internal");
            factor.setEnabled(1);
            factor.setCreatedAt(LocalDateTime.now());
            factorMapper.insert(factor);
            return true;
        } catch (Exception e) {
            logger.error("WebAuthn registration failed: {}", e.getMessage());
            return false;
        }
    }

    /** 认证第一步：返回 PublicKeyCredentialRequestOptions */
    public Map<String, Object> startAssertion(String ip, String userAgent) {
        List<AdminMfaFactor> factors = listWebAuthnFactors();
        if (factors.isEmpty()) {
            return null;
        }
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String challengeB64 = b64(random);
        String token = newToken();
        challenges.put(token, new Challenge(challengeB64, "assert", ip, hash(userAgent), null, System.currentTimeMillis()));

        List<Map<String, Object>> allow = new ArrayList<>();
        for (AdminMfaFactor factor : factors) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", "public-key");
            item.put("id", factor.getCredentialId());
            // 不发送 transports：安卓 Google 密码管理器常为 internal+hybrid，
            // 写死 internal 会被浏览器过滤掉，导致手机上选不到凭据
            allow.add(item);
        }

        Map<String, Object> options = new LinkedHashMap<>();
        options.put("challenge", challengeB64);
        options.put("rpId", rpId());
        options.put("timeout", TIMEOUT_MS);
        options.put("userVerification", "required");
        options.put("allowCredentials", allow);

        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("publicKey", options);
        return result;
    }

    /** 认证第二步：校验断言签名 */
    public boolean finishAssertion(String token, String ip, String userAgent, Map<String, Object> credential) {
        Challenge challenge = take(context(token, "assert", ip, userAgent));
        if (challenge == null) {
            logger.warn("WebAuthn assertion: challenge not found or expired");
            return false;
        }
        try {
            String credentialId = str(credential, "id");
            byte[] clientDataJson = b64d(str(credential, "clientDataJSON"));
            byte[] authData = b64d(str(credential, "authenticatorData"));
            byte[] signature = b64d(str(credential, "signature"));

            if (!verifyClientData(clientDataJson, "webauthn.get", challenge.value())) {
                return false;
            }

            AdminMfaFactor factor = findByCredentialId(credentialId);
            if (factor == null) {
                logger.warn("WebAuthn assertion: credential not registered");
                return false;
            }

            if (authData.length < 37) {
                return false;
            }
            if (!MessageDigest.isEqual(slice(authData, 0, 32), DigestUtils.sha256(rpId()))) {
                logger.warn("WebAuthn assertion: rpIdHash mismatch");
                return false;
            }
            int flags = authData[32] & 0xFF;
            if ((flags & 0x01) == 0 || (flags & 0x04) == 0) {
                logger.warn("WebAuthn assertion: user not present/verified");
                return false;
            }
            long signCount = ((authData[33] & 0xFFL) << 24) | ((authData[34] & 0xFFL) << 16)
                    | ((authData[35] & 0xFFL) << 8) | (authData[36] & 0xFFL);

            byte[] signed = concat(authData, DigestUtils.sha256(clientDataJson));
            if (!verifyEs256(factor.getPublicKey(), signed, signature)) {
                logger.warn("WebAuthn assertion: signature invalid");
                return false;
            }

            long stored = factor.getSignCount() == null ? 0 : factor.getSignCount();
            if (stored > 0 && signCount > 0 && signCount <= stored) {
                logger.warn("WebAuthn assertion: signCount regression (stored={}, received={})", stored, signCount);
                return false;
            }

            factor.setSignCount(Math.max(stored, signCount));
            factor.setLastUsedAt(LocalDateTime.now());
            factorMapper.updateById(factor);
            return true;
        } catch (Exception e) {
            logger.error("WebAuthn assertion failed: {}", e.getMessage());
            return false;
        }
    }

    public List<AdminMfaFactor> listWebAuthnFactors() {
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AdminMfaFactor> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getType, AdminMfaFactor.TYPE_WEBAUTHN)
                .eq(AdminMfaFactor::getEnabled, 1)
                .orderByAsc(AdminMfaFactor::getId);
        return factorMapper.selectList(wrapper);
    }

    public AdminMfaFactor findByCredentialId(String credentialId) {
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AdminMfaFactor> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getCredentialId, credentialId)
                .eq(AdminMfaFactor::getType, AdminMfaFactor.TYPE_WEBAUTHN);
        return factorMapper.selectOne(wrapper);
    }

    // ---------- 内部工具 ----------

    private String rpId() {
        return siteDomain;
    }

    private boolean verifyClientData(byte[] clientDataJson, String expectedType, String expectedChallenge) throws Exception {
        JsonNode node = MAPPER.readTree(clientDataJson);
        String type = node.path("type").asText("");
        String challenge = node.path("challenge").asText("");
        String origin = node.path("origin").asText("");
        if (!expectedType.equals(type)) {
            logger.warn("WebAuthn clientData type mismatch: {}", type);
            return false;
        }
        if (!expectedChallenge.equals(challenge)) {
            logger.warn("WebAuthn clientData challenge mismatch");
            return false;
        }
        String expectedOrigin = "https://" + rpId();
        if (!expectedOrigin.equals(origin)) {
            logger.warn("WebAuthn clientData origin mismatch: {}", origin);
            return false;
        }
        return true;
    }

    private boolean isEs256(byte[] coseKey) {
        try {
            Map<?, ?> map = (Map<?, ?>) Cbor.decode(coseKey);
            Object kty = map.get(1L);
            Object crv = map.get(-1L);
            Object alg = map.get(3L);
            return kty instanceof Long && ((Long) kty) == 2L
                    && crv instanceof Long && ((Long) crv) == 1L
                    && (alg == null || (alg instanceof Long && ((Long) alg) == -7L));
        } catch (Exception e) {
            return false;
        }
    }

    private PublicKey toPublicKey(String coseKeyB64) throws Exception {
        Map<?, ?> map = (Map<?, ?>) Cbor.decode(b64d(coseKeyB64));
        byte[] x = (byte[]) map.get(-2L);
        byte[] y = (byte[]) map.get(-3L);
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec ecParameters = parameters.getParameterSpec(ECParameterSpec.class);
        ECPoint point = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, ecParameters));
    }

    private boolean verifyEs256(String coseKeyB64, byte[] signedData, byte[] signature) {
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(toPublicKey(coseKeyB64));
            verifier.update(signedData);
            return verifier.verify(signature);
        } catch (Exception e) {
            logger.warn("ES256 verify error: {}", e.getMessage());
            return false;
        }
    }

    private String context(String token, String kind, String ip, String userAgent) {
        Challenge challenge = token == null ? null : challenges.getIfPresent(token);
        if (challenge == null) {
            return null;
        }
        if (!challenge.kind().equals(kind)
                || !challenge.ip().equals(ip)
                || !challenge.uaHash().equals(hash(userAgent))) {
            challenges.invalidate(token);
            return null;
        }
        return token;
    }

    private Challenge take(String token) {
        if (token == null) {
            return null;
        }
        Challenge challenge = challenges.getIfPresent(token);
        if (challenge != null) {
            challenges.invalidate(token);
        }
        return challenge;
    }

    private static String str(Map<String, Object> map, String key) {
        Object value = map == null ? null : map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static byte[] b64d(String value) {
        if (value == null) {
            throw new IllegalArgumentException("missing base64url value");
        }
        String normalized = value.replace('-', '+').replace('_', '/');
        int padding = (4 - normalized.length() % 4) % 4;
        return Base64.getDecoder().decode(normalized + "=".repeat(padding));
    }

    private static String b64(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String hex(byte[] value) {
        StringBuilder sb = new StringBuilder();
        for (byte b : value) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static byte[] slice(byte[] data, int from, int length) {
        byte[] out = new byte[length];
        System.arraycopy(data, from, out, 0, length);
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return b64(bytes);
    }

    private static String hash(String value) {
        return DigestUtils.sha256Hex(value == null ? "" : value);
    }
}
