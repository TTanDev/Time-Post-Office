package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.SiteConfig;
import com.unseenletter.mapper.SiteConfigMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class SiteConfigService {

    private final SiteConfigMapper mapper;

    public SiteConfigService(SiteConfigMapper mapper) {
        this.mapper = mapper;
    }

    public String getValue(String key, String defaultValue) {
        LambdaQueryWrapper<SiteConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SiteConfig::getConfigKey, key);
        SiteConfig config = mapper.selectOne(wrapper);
        return config != null ? config.getConfigValue() : defaultValue;
    }

    public boolean isMaintenanceMode() {
        return "1".equals(getValue("maintenance_mode", "0"));
    }

    public String getMaintenanceNotice() {
        return getValue("maintenance_notice", "系统维护中，暂时无法提交信件，请稍后再试。");
    }

    public String getSiteNotice() {
        return getValue("site_notice", "");
    }

    public List<SiteConfig> listAll() {
        return mapper.selectList(null);
    }

    public void updateValue(String key, String value) {
        LambdaQueryWrapper<SiteConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SiteConfig::getConfigKey, key);
        SiteConfig config = mapper.selectOne(wrapper);
        if (config != null) {
            config.setConfigValue(value);
            mapper.updateById(config);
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
        Map<String, SiteConfig> records = listAll().stream()
                .collect(Collectors.toMap(SiteConfig::getConfigKey, Function.identity(), (a, b) -> a));
        List<Map<String, Object>> tabs = new ArrayList<>();
        tabs.add(tab("site", "站点配置", List.of(
                group("展示与维护", List.of(
                        item(records, "maintenance_mode", "维护模式", "switch", null, "开启后公开提交入口会进入维护状态"),
                        item(records, "maintenance_notice", "维护公告", "textarea", null, "维护模式下展示给用户的提示"),
                        item(records, "site_notice", "站点公告", "textarea", null, "公开页面展示的站点公告，留空则不显示")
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

    private Map<String, Object> item(Map<String, SiteConfig> records, String key, String label, String type,
                                     String unit, String help) {
        SiteConfig config = records.get(key);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("label", label);
        item.put("type", type);
        item.put("unit", unit);
        item.put("help", help);
        item.put("value", config == null ? "" : config.getConfigValue());
        item.put("description", config == null ? help : config.getDescription());
        return item;
    }
}
