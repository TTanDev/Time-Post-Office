package com.unseenletter.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Service
public class IpLocationService {

    private static final Logger logger = LoggerFactory.getLogger(IpLocationService.class);
    private static final String API_URL = "https://ip9.com.cn/get?ip=";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public record IpLocation(String ip, String country, String prov, String city, String area, String isp) {}

    /**
     * 查询IP地域信息
     */
    public IpLocation getLocation(String ip) {
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            return new IpLocation(ip, "未知", "未知", "未知", "未知", "未知");
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(API_URL + ip))
                    .header("User-Agent", "UnseenLetter/1.0")
                    .GET()
                    .timeout(Duration.ofSeconds(5))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                JsonNode json = objectMapper.readTree(response.body());

                if (json.has("ret") && json.get("ret").asInt() == 200 && json.has("data")) {
                    JsonNode data = json.get("data");
                    String country = getField(data, "country", "未知");
                    String prov = getField(data, "prov", "未知");
                    String city = getField(data, "city", "未知");
                    String area = getField(data, "area", "未知");
                    String isp = getField(data, "isp", "未知");

                    return new IpLocation(ip, country, prov, city, area, isp);
                }
            }

            logger.warn("IP location API returned unexpected response for ip={}", ip);
            return new IpLocation(ip, "未知", "未知", "未知", "未知", "未知");

        } catch (Exception e) {
            logger.error("Failed to get IP location for ip={}: {}", ip, e.getMessage());
            return new IpLocation(ip, "未知", "未知", "未知", "未知", "未知");
        }
    }

    private String getField(JsonNode node, String field, String defaultValue) {
        if (node.has(field) && !node.get(field).isNull()) {
            String value = node.get(field).asText();
            return (value != null && !value.isEmpty()) ? value : defaultValue;
        }
        return defaultValue;
    }
}
