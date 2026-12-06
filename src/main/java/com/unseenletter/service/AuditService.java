package com.unseenletter.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.unseenletter.util.AliyunApiSigner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Service
public class AuditService {

    private static final Logger logger = LoggerFactory.getLogger(AuditService.class);
    private static final String VERSION = "2019-12-30";

    @Value("${aliyun.viapi.endpoint:imageaudit.cn-shanghai.aliyuncs.com}")
    private String endpoint;

    @Value("${aliyun.viapi.region-id:cn-shanghai}")
    private String regionId;

    @Value("${aliyun.viapi.access-key-id}")
    private String accessKeyId;

    @Value("${aliyun.viapi.access-key-secret}")
    private String accessKeySecret;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public static final String PASS = "pass";
    public static final String BLOCK = "block";
    public static final String REVIEW = "review";

    public record AuditResult(boolean success, String suggestion, String reason) {}

    /**
     * 审核文本内容
     * 检测场景：spam(垃圾), politics(敏感), abuse(辱骂), terrorism(暴恐), porn(鉴黄), flood(灌水), contraband(违禁), ad(广告)
     */
    public AuditResult auditText(String content) {
        if (content == null || content.isEmpty()) {
            return new AuditResult(true, PASS, null);
        }

        try {
            // 构建业务参数
            Map<String, String> bizParams = new HashMap<>();
            bizParams.put("Tasks.1.Content", content);
            bizParams.put("Labels.1.Label", "spam");
            bizParams.put("Labels.2.Label", "politics");
            bizParams.put("Labels.3.Label", "abuse");
            bizParams.put("Labels.4.Label", "terrorism");
            bizParams.put("Labels.5.Label", "porn");
            bizParams.put("Labels.6.Label", "contraband");
            bizParams.put("Labels.7.Label", "ad");

            // 生成签名 POST 表单体，避免正文较长时触发 414 URI Too Long
            String formBody = AliyunApiSigner.buildSignedPostBody(VERSION, "ScanText",
                    regionId, accessKeyId, accessKeySecret, bizParams);

            // 发送请求
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://" + endpoint + "/"))
                    .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(formBody))
                    .timeout(Duration.ofSeconds(30))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new RuntimeException("Text audit API returned status " + response.statusCode());
            }

            JsonNode json = objectMapper.readTree(response.body());

            // 解析结果
            if (json.has("Data") && json.get("Data").has("Elements")) {
                JsonNode elements = json.get("Data").get("Elements");
                if (elements.isArray() && !elements.isEmpty()) {
                    for (JsonNode element : elements) {
                        if (element.has("Results")) {
                            JsonNode results = element.get("Results");
                            if (results.isArray() && !results.isEmpty()) {
                                for (JsonNode result : results) {
                                    String suggestion = result.has("Suggestion") ? result.get("Suggestion").asText() : "";
                                    String label = result.has("Label") ? result.get("Label").asText() : "";

                                    if (BLOCK.equals(suggestion)) {
                                        String reason = "Text audit blocked: " + label;
                                        logger.info("Text audit blocked: label={}", label);
                                        return new AuditResult(true, BLOCK, reason);
                                    }

                                    if (REVIEW.equals(suggestion)) {
                                        String reason = "Text audit review: " + label;
                                        logger.info("Text audit review: label={}", label);
                                        return new AuditResult(true, REVIEW, reason);
                                    }
                                }
                            }
                        }
                    }
                }
            }

            logger.info("Text audit passed");
            return new AuditResult(true, PASS, null);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            logger.error("Text audit error: {}", e.getMessage(), e);
            throw new RuntimeException("Text audit failed: " + e.getMessage(), e);
        }
    }
}
