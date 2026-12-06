package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.AdminLoginLog;
import com.unseenletter.mapper.AdminLoginLogMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class AdminLoginLogService {

    private final AdminLoginLogMapper mapper;

    public AdminLoginLogService(AdminLoginLogMapper mapper) {
        this.mapper = mapper;
    }

    public void save(String ip, String userAgent) {
        AdminLoginLog log = new AdminLoginLog();
        log.setLoginTime(LocalDateTime.now());
        log.setIp(ip);
        log.setDeviceType(parseDeviceType(userAgent));
        mapper.insert(log);
    }

    public Page<AdminLoginLog> list(int page, int size) {
        Page<AdminLoginLog> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<AdminLoginLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByDesc(AdminLoginLog::getLoginTime);
        return mapper.selectPage(pageParam, wrapper);
    }

    private String parseDeviceType(String ua) {
        if (ua == null) return "Unknown";
        String lower = ua.toLowerCase();
        if (lower.contains("iphone")) return "iPhone";
        if (lower.contains("ipad")) return "iPad";
        if (lower.contains("android")) return "Android";
        if (lower.contains("windows") || lower.contains("macintosh") || lower.contains("linux")) return "PC";
        return "Unknown";
    }
}
