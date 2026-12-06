package com.unseenletter.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.EmailBlacklist;
import com.unseenletter.service.EmailBlacklistService;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/blacklist")
public class EmailBlacklistController {

    private final EmailBlacklistService service;
    private final OperationLogService operationLogService;

    public EmailBlacklistController(EmailBlacklistService service, OperationLogService operationLogService) {
        this.service = service;
        this.operationLogService = operationLogService;
    }

    @GetMapping("/list")
    public Result<Page<EmailBlacklist>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.success(service.list(page, Math.min(size, 100)));
    }

    @PostMapping("/add")
    public Result<String> add(@RequestBody EmailBlacklist entry, HttpServletRequest request) {
        if (entry.getEmailPattern() == null || entry.getEmailPattern().isEmpty()) {
            return Result.error("邮箱模式不能为空");
        }
        service.add(entry);
        operationLogService.log("blacklist", null, "添加黑名单: " + entry.getEmailPattern(), IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/update")
    public Result<String> update(@RequestBody EmailBlacklist entry, HttpServletRequest request) {
        service.update(entry);
        operationLogService.log("blacklist", entry.getId(), "更新黑名单: " + entry.getEmailPattern(), IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/delete")
    public Result<String> delete(@RequestBody Map<String, Long> body, HttpServletRequest request) {
        Long id = body.get("id");
        if (id == null) return Result.error("缺少ID");
        service.delete(id);
        operationLogService.log("blacklist", id, "删除黑名单", IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/toggle")
    public Result<String> toggle(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Long id = ((Number) body.get("id")).longValue();
        int active = ((Number) body.get("active")).intValue();
        service.toggleActive(id, active);
        operationLogService.log("blacklist", id, active == 1 ? "启用黑名单" : "禁用黑名单", IpUtil.getClientIp(request));
        return Result.success("OK");
    }
}
