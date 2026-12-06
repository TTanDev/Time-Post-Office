package com.unseenletter.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 阿里云 API 签名工具类
 * 用于调用阿里云视觉智能开放平台 API
 */
public class AliyunApiSigner {

    private static final String API_HTTP_METHOD = "POST";
    private static final String SIGNATURE_METHOD = "HMAC-SHA1";
    private static final String SIGNATURE_VERSION = "1.0";
    private static final String FORMAT = "JSON";

    private static final DateTimeFormatter ISO_UTC_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    /**
     * 构建签名并生成请求 URL
     */
    public static String buildSignedUrl(String endpoint, String version, String action,
                                        String accessKeyId, String accessSecret,
                                        Map<String, String> bizParams) throws Exception {
        String body = buildSignedPostBody(version, action, accessKeyId, accessSecret, bizParams);
        return "https://" + endpoint + "/?" + body;
    }

    /**
     * 构建签名并生成 application/x-www-form-urlencoded POST 表单体，避免长文本触发 414 URI Too Long
     */
    public static String buildSignedPostBody(String version, String action,
                                             String accessKeyId, String accessSecret,
                                             Map<String, String> bizParams) throws Exception {
        return buildSignedPostBody(version, action, "cn-shanghai", accessKeyId, accessSecret, bizParams);
    }

    public static String buildSignedPostBody(String version, String action, String regionId,
                                             String accessKeyId, String accessSecret,
                                             Map<String, String> bizParams) throws Exception {
        Map<String, String> params = new HashMap<>();

        // 1. 系统参数
        params.put("SignatureMethod", SIGNATURE_METHOD);
        params.put("SignatureNonce", UUID.randomUUID().toString());
        params.put("AccessKeyId", accessKeyId);
        params.put("SignatureVersion", SIGNATURE_VERSION);
        params.put("Timestamp", ISO_UTC_FORMATTER.format(Instant.now()));
        params.put("Format", FORMAT);
        params.put("RegionId", regionId == null || regionId.isBlank() ? "cn-shanghai" : regionId);

        // 2. 业务API参数
        params.put("Version", version);
        params.put("Action", action);

        if (bizParams != null && !bizParams.isEmpty()) {
            params.putAll(bizParams);
        }

        // 3. 去除签名关键字Key
        params.remove("Signature");

        // 4. 参数KEY排序
        TreeMap<String, String> sortParams = new TreeMap<>(params);

        // 5. 构造待签名的字符串
        StringBuilder sortQueryStringTmp = new StringBuilder();
        for (Map.Entry<String, String> entry : sortParams.entrySet()) {
            sortQueryStringTmp.append("&")
                    .append(specialUrlEncode(entry.getKey()))
                    .append("=")
                    .append(specialUrlEncode(entry.getValue()));
        }
        String sortedQueryString = sortQueryStringTmp.substring(1); // 去除第一个多余的&符号

        StringBuilder stringToSign = new StringBuilder();
        stringToSign.append(API_HTTP_METHOD).append("&");
        stringToSign.append(specialUrlEncode("/")).append("&");
        stringToSign.append(specialUrlEncode(sortedQueryString));

        // 6. 签名
        String sign = sign(accessSecret + "&", stringToSign.toString());
        String signature = specialUrlEncode(sign);

        // 7. 返回表单体
        return "Signature=" + signature + sortQueryStringTmp;
    }

    /**
     * 特殊URL编码
     */
    private static String specialUrlEncode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    /**
     * HmacSHA1 签名
     */
    private static String sign(String accessSecret, String stringToSign) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(accessSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signData);
    }
}
