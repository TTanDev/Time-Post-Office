package com.unseenletter.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.AdminOperationLog;
import com.unseenletter.service.OperationLogService;
import com.unseenletter.util.Result;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/admin/operation-log")
public class OperationLogController {

    private final OperationLogService service;

    public OperationLogController(OperationLogService service) {
        this.service = service;
    }

    @GetMapping("/list")
    public Result<Page<AdminOperationLog>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String result) {
        LocalDateTime startTime = parseStartDate(startDate);
        LocalDateTime endTime = parseEndDate(endDate);
        return Result.success(service.list(page, Math.min(size, 100), type, keyword, startTime, endTime, result));
    }

    private LocalDateTime parseStartDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value).atStartOfDay();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private LocalDateTime parseEndDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value).atTime(23, 59, 59);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
