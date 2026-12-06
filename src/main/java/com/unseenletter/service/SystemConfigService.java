package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.SystemConfig;
import com.unseenletter.mapper.SystemConfigMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class SystemConfigService {

    private final SystemConfigMapper mapper;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public SystemConfigService(SystemConfigMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    public void refreshCache() {
        List<SystemConfig> all = mapper.selectList(null);
        Map<String, String> fresh = new ConcurrentHashMap<>();
        if (all != null) {
            for (SystemConfig cfg : all) {
                if (cfg.getConfigKey() != null && cfg.getConfigValue() != null) {
                    fresh.put(cfg.getConfigKey(), cfg.getConfigValue());
                }
            }
        }
        cache.clear();
        cache.putAll(fresh);
    }

    public String getValue(String key, String defaultValue) {
        String cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        LambdaQueryWrapper<SystemConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SystemConfig::getConfigKey, key);
        SystemConfig config = mapper.selectOne(wrapper);
        if (config != null && config.getConfigValue() != null) {
            cache.put(key, config.getConfigValue());
            return config.getConfigValue();
        }
        return defaultValue;
    }

    public int getIntValue(String key, int defaultValue) {
        String value = getValue(key, null);
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public int getDeliveryMinHours() {
        return Math.max(1, getIntValue("delivery_min_hours", 5));
    }

    public int getAuditQpsLimit() {
        return Math.max(1, Math.min(50, getIntValue("audit_qps_limit", 4)));
    }

    public int getVerifyCodeExpire() {
        return Math.max(60, getIntValue("verify_code_expire", 300));
    }

    public int getVerifyCodeInterval() {
        return Math.max(10, getIntValue("verify_code_interval", 60));
    }

    public int getSubmitRateLimit() {
        return Math.max(1, getIntValue("submit_rate_limit", 10));
    }

    public int getSubmitRateWindow() {
        return Math.max(10, getIntValue("submit_rate_window", 60));
    }

    public int getQueryRateLimit() {
        return Math.max(1, getIntValue("query_rate_limit", 30));
    }

    public int getQueryRateWindow() {
        return Math.max(10, getIntValue("query_rate_window", 60));
    }

    public List<SystemConfig> listAll() {
        return mapper.selectList(null);
    }

    public void updateValue(String key, String value) {
        LambdaQueryWrapper<SystemConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SystemConfig::getConfigKey, key);
        SystemConfig config = mapper.selectOne(wrapper);
        if (config != null) {
            config.setConfigValue(value);
            mapper.updateById(config);
            cache.put(key, value);
        }
    }

    @Transactional
    public void batchUpdate(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                updateValue(entry.getKey(), entry.getValue());
            }
        }
    }

    public Map<String, Object> listWithMeta() {
        Map<String, SystemConfig> records = listAll().stream()
                .collect(Collectors.toMap(SystemConfig::getConfigKey, Function.identity(), (a, b) -> a));

        List<Map<String, Object>> tabs = new ArrayList<>();
        tabs.add(tab("basic", "基础配置", List.of(
                group("投递策略", List.of(
                        item(records, "delivery_min_hours", "信件最低等待时间", "number", "小时", "提交信件后距离投递时间的最小间隔", 1, 720),
                        item(records, "audit_qps_limit", "审核接口限流", "number", "次/秒", "AI 审核接口每秒最大调用次数", 1, 50)
                )),
                group("验证码与访问限制", List.of(
                        item(records, "verify_code_expire", "验证码有效期", "number", "秒", "邮箱验证码可使用时长", 60, 1800),
                        item(records, "verify_code_interval", "验证码发送间隔", "number", "秒", "同一邮箱再次获取验证码的最小间隔", 10, 600),
                        item(records, "submit_rate_limit", "提交接口上限", "number", "次", "提交接口单窗口最大请求数", 1, 200),
                        item(records, "submit_rate_window", "提交限流窗口", "number", "秒", "提交接口限流窗口时长", 10, 3600),
                        item(records, "query_rate_limit", "查询接口上限", "number", "次", "查询接口单窗口最大请求数", 1, 500),
                        item(records, "query_rate_window", "查询限流窗口", "number", "秒", "查询接口限流窗口时长", 10, 3600)
                ))
        )));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tabs", tabs);
        result.put("records", new ArrayList<>(records.values()));
        return result;
    }

    private Map<String, Object> tab(String key, String label, List<Map<String, Object>> groups) {
        Map<String, Object> tab = new LinkedHashMap<>();
        tab.put("key", key);
        tab.put("label", label);
        tab.put("groups", groups);
        return tab;
    }

    private Map<String, Object> group(String title, List<Map<String, Object>> items) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("title", title);
        group.put("items", items);
        return group;
    }

    private Map<String, Object> item(Map<String, SystemConfig> records, String key, String label, String type,
                                     String unit, String help, Integer min, Integer max) {
        SystemConfig config = records.get(key);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("label", label);
        item.put("type", type);
        item.put("unit", unit);
        item.put("help", help);
        item.put("value", config == null ? "" : config.getConfigValue());
        item.put("description", config == null ? help : config.getDescription());
        item.put("min", min);
        item.put("max", max);
        return item;
    }
}
