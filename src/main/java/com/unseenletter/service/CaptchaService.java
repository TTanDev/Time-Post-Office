package com.unseenletter.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Service
public class CaptchaService {

    private static final Logger log = LoggerFactory.getLogger(CaptchaService.class);
    private static final String API_SERVER = "https://captcha.alicaptcha.com";

    @Value("${app.captcha.app-id}")
    private String appId;

    @Value("${app.captcha.app-key}")
    private String appKey;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public record CaptchaResult(boolean valid, String reason) {}

    public CaptchaResult verify(String lotNumber, String captchaOutput, String passToken, String genTime) {
        if (appId == null || appKey == null || appId.isEmpty()) {
            log.error("Captcha not configured, rejecting verification");
            return new CaptchaResult(false, "图形验证服务未配置");
        }

        if (lotNumber == null || captchaOutput == null || passToken == null || genTime == null) {
            log.warn("Captcha params incomplete: lotNumber={}, captchaOutput={}, passToken={}, genTime={}",
                    lotNumber, captchaOutput != null ? "present" : null, passToken != null ? "present" : null, genTime);
            return new CaptchaResult(false, "图形验证参数不完整");
        }

        try {
            String signToken = hmacSha256(lotNumber, appKey);

            // captcha_id 放在 URL 参数中，其他参数放在请求体中
            String body = "lot_number=" + urlEncode(lotNumber)
                    + "&captcha_output=" + urlEncode(captchaOutput)
                    + "&pass_token=" + urlEncode(passToken)
                    + "&gen_time=" + urlEncode(genTime)
                    + "&sign_token=" + urlEncode(signToken);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(API_SERVER + "/validate?captcha_id=" + urlEncode(appId)))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .timeout(Duration.ofSeconds(10))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                JsonNode json = objectMapper.readTree(response.body());
                String result = json.has("result") ? json.get("result").asText() : "";
                if ("success".equals(result)) {
                    return new CaptchaResult(true, "ok");
                }
                String reason = json.has("reason") ? json.get("reason").asText() : "verify failed";
                log.warn("Captcha verify failed: {}", reason);
                return new CaptchaResult(false, reason);
            }
            log.warn("Captcha API returned status {}", response.statusCode());
            return new CaptchaResult(false, "图形验证服务异常");
        } catch (Exception e) {
            log.error("Captcha verify error", e);
            return new CaptchaResult(false, "图形验证服务异常");
        }
    }

    private String hmacSha256(String data, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        SecretKeySpec keySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        mac.init(keySpec);
        byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
