package com.unseenletter.controller;

import com.unseenletter.entity.SystemConfig;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.service.SystemConfigService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/config")
public class SystemConfigController {

    private final SystemConfigService configService;
    private final OperationLogService operationLogService;

    public SystemConfigController(SystemConfigService configService, OperationLogService operationLogService) {
        this.configService = configService;
        this.operationLogService = operationLogService;
    }

    @GetMapping("/list")
    public Result<List<SystemConfig>> list() {
        return Result.success(configService.listAll());
    }

    @GetMapping("/meta-list")
    public Result<Map<String, Object>> metaList() {
        return Result.success(configService.listWithMeta());
    }

    @PostMapping("/update")
    public Result<String> update(@RequestBody Map<String, String> body, HttpServletRequest request) {
        String key = body.get("key");
        String value = body.get("value");
        if (key == null || value == null) {
            return Result.error("参数不完整");
        }
        configService.updateValue(key, value);
        operationLogService.log("config", null, "更新配置: " + key + " = " + value, IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/batch-update")
    public Result<String> batchUpdate(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Object items = body.get("items");
        Map<String, String> updates = new LinkedHashMap<>();
        if (items instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Object key = map.get("key");
                    Object value = map.get("value");
                    if (key != null && value != null) {
                        updates.put(String.valueOf(key), String.valueOf(value));
                    }
                }
            }
        } else {
            Object values = body.get("values");
            if (values instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        updates.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                    }
                }
            }
        }
        if (updates.isEmpty()) {
            return Result.error("没有可更新的配置项");
        }
        configService.batchUpdate(updates);
        operationLogService.log("config", null, "批量更新系统配置: " + updates.keySet(), IpUtil.getClientIp(request));
        return Result.success("OK");
    }
}
