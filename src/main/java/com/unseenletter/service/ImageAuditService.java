package com.unseenletter.service;

import com.aliyun.imageaudit20191230.Client;
import com.aliyun.imageaudit20191230.models.ScanImageAdvanceRequest;
import com.aliyun.imageaudit20191230.models.ScanImageResponse;
import com.aliyun.teaopenapi.models.Config;
import com.aliyun.teautil.models.RuntimeOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

@Service
public class ImageAuditService {

    private static final Logger logger = LoggerFactory.getLogger(ImageAuditService.class);
    private static final int IMAGE_CONNECT_TIMEOUT_MS = 5_000;
    private static final int IMAGE_READ_TIMEOUT_MS = 10_000;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;

    @Value("${aliyun.viapi.endpoint:imageaudit.cn-shanghai.aliyuncs.com}")
    private String viapiEndpoint;

    @Value("${aliyun.viapi.access-key-id}")
    private String accessKeyId;

    @Value("${aliyun.viapi.access-key-secret}")
    private String accessKeySecret;

    /** OSS 上传域名从配置读取，换 bucket/区域不需要改代码 */
    private final OssService ossService;

    private Client client;

    public ImageAuditService(OssService ossService) {
        this.ossService = ossService;
    }

    public record AuditResult(boolean success, String suggestion, String reason) {
        public static final String PASS = "pass";
        public static final String BLOCK = "block";
        public static final String REVIEW = "review";
    }

    private synchronized Client getClient() throws Exception {
        if (client == null) {
            Config config = new Config()
                    .setAccessKeyId(accessKeyId)
                    .setAccessKeySecret(accessKeySecret);
            config.endpoint = viapiEndpoint;
            client = new Client(config);
            logger.info("ImageAudit SDK client initialized");
        }
        return client;
    }

    /**
     * 审核图片（支持多张，逗号分隔的URL）
     * 检测场景：porn(鉴黄), terrorism(敏感内容), ad(广告), live(不良场景), logo(Logo)
     */
    public AuditResult auditImage(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            return new AuditResult(true, AuditResult.PASS, null);
        }

        String[] urls = imageUrl.split(",");
        AuditResult reviewResult = null;
        for (String singleUrl : urls) {
            String trimmed = singleUrl.trim();
            if (trimmed.isEmpty()) continue;

            AuditResult result = auditSingleImage(trimmed);
            if (AuditResult.BLOCK.equals(result.suggestion())) {
                return result;
            }
            if (AuditResult.REVIEW.equals(result.suggestion()) && reviewResult == null) {
                reviewResult = result;
            }
        }

        return reviewResult != null ? reviewResult : new AuditResult(true, AuditResult.PASS, null);
    }

    /**
     * 审核单张图片
     * 使用SDK的ScanImageAdvanceRequest，从OSS下载图片后以InputStream形式传给API
     */
    public AuditResult auditSingleImage(String imageUrl) {
        try {
            // SSRF 防护：只允许访问本站 OSS 上传域名且位于受控上传目录内
            String ossPrefix = ossService.getUploadEndpoint();
            if (ossPrefix.endsWith("/")) {
                ossPrefix = ossPrefix.substring(0, ossPrefix.length() - 1);
            }
            String dir = ossService.getDir() == null ? "" : ossService.getDir();
            if (dir.startsWith("/")) {
                dir = dir.substring(1);
            }
            String allowedPrefix = ossPrefix + "/" + dir;
            if (imageUrl == null || !imageUrl.startsWith(allowedPrefix)
                    || imageUrl.contains("..") || imageUrl.contains("?") || imageUrl.contains("#")) {
                logger.warn("Image audit rejected non-OSS URL: {}", imageUrl);
                return new AuditResult(true, AuditResult.BLOCK, "图片地址不允许");
            }

            logger.info("Starting image audit for: {}", imageUrl);

            // 从OSS下载图片（带连接/读取超时、禁用重定向、限制最大 10MB）
            byte[] imageBytes = downloadImageBytes(imageUrl);
            logger.info("Image downloaded from OSS: {}, bytes={}", imageUrl, imageBytes.length);

            try (InputStream inputStream = new ByteArrayInputStream(imageBytes)) {
                // 构建图片审核请求
                ScanImageAdvanceRequest.ScanImageAdvanceRequestTask task = new ScanImageAdvanceRequest.ScanImageAdvanceRequestTask();
                task.setImageURLObject(inputStream);
                task.setDataId("img-" + System.currentTimeMillis());

                // 设置检测场景
                List<String> sceneList = new ArrayList<>();
                sceneList.add("porn");       // 鉴黄
                sceneList.add("terrorism");  // 敏感内容
                sceneList.add("ad");         // 广告
                sceneList.add("live");       // 不良场景
                sceneList.add("logo");       // Logo

                ScanImageAdvanceRequest scanImageRequest = new ScanImageAdvanceRequest()
                        .setTask(java.util.Arrays.asList(task))
                        .setScene(sceneList);

                // 调用API
                logger.info("Calling image audit API for: {}", imageUrl);
                RuntimeOptions runtime = new RuntimeOptions();
                runtime.connectTimeout = 10_000;
                runtime.readTimeout = 30_000;
                ScanImageResponse response = getClient().scanImageAdvance(scanImageRequest, runtime);

                // 解析结果
                AuditResult reviewResult = null;
                if (response.getBody() != null && response.getBody().getData() != null) {
                    var data = response.getBody().getData();
                    if (data.getResults() != null) {
                        for (var result : data.getResults()) {
                            if (result.getSubResults() != null) {
                                for (var subResult : result.getSubResults()) {
                                    String suggestion = subResult.getSuggestion() != null ? subResult.getSuggestion() : "";
                                    String scene = subResult.getScene() != null ? subResult.getScene() : "";
                                    String label = subResult.getLabel() != null ? subResult.getLabel() : "";

                                    if (AuditResult.BLOCK.equals(suggestion)) {
                                        String reason = "Image audit blocked: " + scene + " - " + label;
                                        logger.info("Image audit blocked: scene={}, label={}", scene, label);
                                        return new AuditResult(true, AuditResult.BLOCK, reason);
                                    }

                                    if (AuditResult.REVIEW.equals(suggestion) && reviewResult == null) {
                                        String reason = "Image audit review: " + scene + " - " + label;
                                        logger.info("Image audit review: scene={}, label={}", scene, label);
                                        reviewResult = new AuditResult(true, AuditResult.REVIEW, reason);
                                    }
                                }
                            }
                        }
                    }
                }

                if (reviewResult != null) {
                    return reviewResult;
                }

                logger.info("Image audit passed: {}", imageUrl);
                return new AuditResult(true, AuditResult.PASS, null);
            }

        } catch (Exception e) {
            logger.error("Image audit error for {}: {}", imageUrl, e.getMessage(), e);
            throw new RuntimeException("Image audit failed for " + imageUrl + ": " + e.getMessage(), e);
        }
    }

    private byte[] downloadImageBytes(String imageUrl) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(imageUrl).openConnection();
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(IMAGE_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(IMAGE_READ_TIMEOUT_MS);
        try {
            int status = conn.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new RuntimeException("OSS returned HTTP " + status);
            }
            long contentLength = conn.getContentLengthLong();
            if (contentLength > MAX_IMAGE_BYTES) {
                throw new RuntimeException("Image size exceeds limit: " + contentLength);
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_IMAGE_BYTES) {
                        throw new RuntimeException("Image size exceeds limit: >" + MAX_IMAGE_BYTES);
                    }
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } finally {
            conn.disconnect();
        }
    }
}
