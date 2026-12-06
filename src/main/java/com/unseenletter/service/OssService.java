package com.unseenletter.service;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.ListObjectsRequest;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.OSSObjectSummary;
import com.aliyun.oss.model.ObjectListing;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PreDestroy;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class OssService {

    private static final Logger logger = LoggerFactory.getLogger(OssService.class);
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"
    );
    private static final DateTimeFormatter ISO_8601_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_DIR_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.of("Asia/Shanghai"));

    @Value("${aliyun.oss.endpoint}")
    private String endpoint;

    @Value("${aliyun.oss.access-key-id}")
    private String accessKeyId;

    @Value("${aliyun.oss.access-key-secret}")
    private String accessKeySecret;

    @Value("${aliyun.oss.bucket-name}")
    private String bucketName;

    @Value("${aliyun.oss.host}")
    private String host;

    @Value("${aliyun.oss.dir}")
    private String dir;

    @Value("${aliyun.oss.upload-endpoint}")
    private String uploadEndpoint;

    private volatile OSS ossClient;

    @Data
    public static class SignatureResponse {
        private String accessKeyId;
        private String policy;
        private String signature;
        private String dir;
        private String key;
        private boolean forbidOverwrite;
        private String host;
        private String uploadHost;
        private long expireTime;
    }

    @PreDestroy
    public void destroy() {
        shutdownClient();
        logger.info("OssService shutdown");
    }

    private synchronized OSS getOssClient() {
        if (ossClient == null) {
            ossClient = new OSSClientBuilder().build(
                    "https://" + endpoint, accessKeyId, accessKeySecret);
            logger.info("OSS client initialized");
        }
        return ossClient;
    }

    private synchronized void shutdownClient() {
        if (ossClient != null) {
            try {
                ossClient.shutdown();
            } catch (Exception ignored) {
            }
            ossClient = null;
        }
    }

    public SignatureResponse getSignature() throws Exception {
        return getSignature(null);
    }

    public SignatureResponse getSignature(String ext) throws Exception {
        String normalizedExt = normalizeExtension(ext);
        String prefix = dir.endsWith("/") ? dir : dir + "/";
        String objectKey = prefix + DATE_DIR_FORMATTER.format(Instant.now()) + "/"
                + UUID.randomUUID().toString().replace("-", "") + normalizedExt;

        long expireTime = 15 * 60;
        long expireEndTime = System.currentTimeMillis() + expireTime * 1000;
        String expirationStr = ISO_8601_UTC.format(Instant.ofEpochMilli(expireEndTime));

        ObjectMapper mapper = new ObjectMapper();
        ObjectNode policyNode = mapper.createObjectNode();
        policyNode.put("expiration", expirationStr);

        ArrayNode conditions = mapper.createArrayNode();
        conditions.add(mapper.createArrayNode().add("content-length-range").add(1).add(10485760));
        // 绑定服务端生成的唯一 objectKey 并禁止覆盖，防止审核通过后被恶意替换
        conditions.add(mapper.createArrayNode().add("eq").add("$key").add(objectKey));
        conditions.add(mapper.createArrayNode().add("eq").add("$x-oss-forbid-overwrite").add("true"));
        policyNode.set("conditions", conditions);

        String policyJson = mapper.writeValueAsString(policyNode);
        String encodedPolicy = Base64.getEncoder().encodeToString(policyJson.getBytes(StandardCharsets.UTF_8));

        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
        javax.crypto.spec.SecretKeySpec keySpec = new javax.crypto.spec.SecretKeySpec(
                accessKeySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA1");
        mac.init(keySpec);
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(encodedPolicy.getBytes(StandardCharsets.UTF_8)));

        SignatureResponse response = new SignatureResponse();
        response.setAccessKeyId(accessKeyId);
        response.setPolicy(encodedPolicy);
        response.setSignature(signature);
        response.setDir(dir);
        response.setKey(objectKey);
        response.setForbidOverwrite(true);
        response.setHost(host);
        response.setUploadHost(uploadEndpoint);
        response.setExpireTime(expireEndTime / 1000);

        return response;
    }

    private String normalizeExtension(String ext) {
        if (ext == null || ext.isBlank()) {
            return ".jpg";
        }
        String normalized = ext.trim().toLowerCase(Locale.ROOT);
        if (!normalized.startsWith(".")) {
            normalized = "." + normalized;
        }
        if (!ALLOWED_EXTENSIONS.contains(normalized)) {
            throw new IllegalArgumentException("不支持的图片格式");
        }
        return normalized;
    }

    public String getImageUrl(String filename) {
        return host + "/" + dir + filename;
    }

    public String getBucketName() {
        return bucketName;
    }

    public String getDir() {
        return dir;
    }

    public String getHost() {
        return host;
    }

    public String getUploadEndpoint() {
        return uploadEndpoint;
    }

    public List<String> listObjectKeys(String bucket, String prefix) {
        List<String> keys = new ArrayList<>();
        String marker = null;
        do {
            ListObjectsRequest request = new ListObjectsRequest(bucket)
                    .withPrefix(prefix)
                    .withMarker(marker)
                    .withMaxKeys(1000);
            ObjectListing listing = getOssClient().listObjects(request);
            for (OSSObjectSummary summary : listing.getObjectSummaries()) {
                keys.add(summary.getKey());
            }
            marker = listing.getNextMarker();
        } while (marker != null && !marker.isEmpty());
        return keys;
    }

    public String readObjectText(String bucket, String key) throws IOException {
        try (OSSObject object = getOssClient().getObject(bucket, key);
             InputStream inputStream = object.getObjectContent()) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    public InputStream openObjectStream(String bucket, String key) {
        return getOssClient().getObject(bucket, key).getObjectContent();
    }

    public void deleteObject(String key) throws Exception {
        try {
            getOssClient().deleteObject(bucketName, key);
        } catch (Exception e) {
            // 连接可能失效，重试一次
            logger.warn("OSS delete failed, retrying: {}", e.getMessage());
            shutdownClient();
            getOssClient().deleteObject(bucketName, key);
        }
    }

    public Map<String, Object> checkAvailable() {
        long start = System.nanoTime();
        Map<String, Object> status = new HashMap<>();
        status.put("bucketName", bucketName);
        status.put("endpoint", endpoint);
        status.put("host", host);
        try {
            ListObjectsRequest request = new ListObjectsRequest(bucketName)
                    .withPrefix(dir)
                    .withMaxKeys(1);
            getOssClient().listObjects(request);
            status.put("available", true);
            status.put("status", "running");
        } catch (Exception e) {
            logger.warn("OSS health check failed: {}", e.getMessage());
            shutdownClient();
            status.put("available", false);
            status.put("status", "error");
            status.put("message", e.getMessage());
        } finally {
            status.put("latencyMs", Math.round((System.nanoTime() - start) / 1_000_000.0));
        }
        return status;
    }
}
