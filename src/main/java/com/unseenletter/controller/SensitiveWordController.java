package com.unseenletter.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.SensitiveWord;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.service.SensitiveWordService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/sensitive-word")
public class SensitiveWordController {

    private final SensitiveWordService service;
    private final OperationLogService operationLogService;

    public SensitiveWordController(SensitiveWordService service, OperationLogService operationLogService) {
        this.service = service;
        this.operationLogService = operationLogService;
    }

    @GetMapping("/list")
    public Result<Page<SensitiveWord>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String category) {
        return Result.success(service.list(page, Math.min(size, 100), category));
    }

    @PostMapping("/add")
    public Result<String> add(@RequestBody SensitiveWord word, HttpServletRequest request) {
        if (word.getWord() == null || word.getWord().isEmpty()) {
            return Result.error("敏感词不能为空");
        }
        service.add(word);
        operationLogService.log("sensitive_word", null, "添加敏感词: " + word.getWord(), IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/update")
    public Result<String> update(@RequestBody SensitiveWord word, HttpServletRequest request) {
        service.update(word);
        operationLogService.log("sensitive_word", word.getId(), "更新敏感词: " + word.getWord(), IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/delete")
    public Result<String> delete(@RequestBody Map<String, Long> body, HttpServletRequest request) {
        Long id = body.get("id");
        if (id == null) return Result.error("缺少ID");
        service.delete(id);
        operationLogService.log("sensitive_word", id, "删除敏感词", IpUtil.getClientIp(request));
        return Result.success("OK");
    }

    @PostMapping("/toggle")
    public Result<String> toggle(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Long id = ((Number) body.get("id")).longValue();
        int active = ((Number) body.get("active")).intValue();
        service.toggleActive(id, active);
        operationLogService.log("sensitive_word", id, active == 1 ? "启用敏感词" : "禁用敏感词", IpUtil.getClientIp(request));
        return Result.success("OK");
    }
}
