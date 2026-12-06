package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.AdminOperationLog;
import com.unseenletter.mapper.AdminOperationLogMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class OperationLogService {

    private final AdminOperationLogMapper mapper;

    public OperationLogService(AdminOperationLogMapper mapper) {
        this.mapper = mapper;
    }

    public void log(String operationType, Long targetId, String detail, String ip) {
        log(operationType, targetId, detail, ip, "管理员", inferResourceType(operationType), targetId == null ? null : String.valueOf(targetId), "success");
    }

    public void log(String operationType, Long targetId, String detail, String ip,
                    String operator, String resourceType, String resourceKey, String result) {
        AdminOperationLog log = new AdminOperationLog();
        log.setOperationTime(LocalDateTime.now());
        log.setOperationType(operationType);
        log.setOperator(operator == null || operator.isBlank() ? "管理员" : operator);
        log.setTargetId(targetId);
        log.setResourceType(resourceType == null || resourceType.isBlank() ? inferResourceType(operationType) : resourceType);
        log.setResourceKey(resourceKey);
        log.setDetail(detail);
        log.setResult(result == null || result.isBlank() ? "success" : result);
        log.setIp(ip);
        mapper.insert(log);
    }

    public Page<AdminOperationLog> list(int page, int size, String type) {
        return list(page, size, type, null, null, null, null);
    }

    public Page<AdminOperationLog> list(int page, int size, String type, String keyword,
                                        LocalDateTime startTime, LocalDateTime endTime) {
        return list(page, size, type, keyword, startTime, endTime, null);
    }

    public Page<AdminOperationLog> list(int page, int size, String type, String keyword,
                                        LocalDateTime startTime, LocalDateTime endTime, String result) {
        Page<AdminOperationLog> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<AdminOperationLog> wrapper = new LambdaQueryWrapper<>();
        if (type != null && !type.isEmpty()) {
            wrapper.eq(AdminOperationLog::getOperationType, type);
        }
        if (result != null && !result.isBlank()) {
            wrapper.eq(AdminOperationLog::getResult, result.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> {
                w.like(AdminOperationLog::getDetail, kw)
                        .or().like(AdminOperationLog::getIp, kw)
                        .or().like(AdminOperationLog::getOperator, kw)
                        .or().like(AdminOperationLog::getResourceType, kw)
                        .or().like(AdminOperationLog::getResourceKey, kw);
                try {
                    w.or().eq(AdminOperationLog::getTargetId, Long.parseLong(kw));
                } catch (NumberFormatException ignored) {
                    // 非数字关键词只匹配详情和 IP。
                }
            });
        }
        if (startTime != null) {
            wrapper.ge(AdminOperationLog::getOperationTime, startTime);
        }
        if (endTime != null) {
            wrapper.le(AdminOperationLog::getOperationTime, endTime);
        }
        wrapper.orderByDesc(AdminOperationLog::getOperationTime);
        return mapper.selectPage(pageParam, wrapper);
    }

    private String inferResourceType(String operationType) {
        if (operationType == null) {
            return "系统";
        }
        return switch (operationType) {
            case "audit", "second_review", "delete", "batch_delete", "export" -> "信件";
            case "config" -> "系统配置";
            case "sensitive_word" -> "敏感词";
            case "blacklist" -> "黑名单";
            case "ADMIN_LOGIN_MFA", "MFA_TOTP_INIT", "MFA_TOTP_ENABLE", "MFA_TOTP_FAILED",
                 "MFA_WEBAUTHN_ADD", "MFA_WEBAUTHN_FAILED", "MFA_RECOVERY_GENERATE",
                 "MFA_RECOVERY_USED", "MFA_RECOVERY_FAILED", "MFA_FACTOR_DELETE",
                 "MFA_TRUST_DEVICE", "MFA_TRUST_DEVICE_REVOKE", "MFA_TRUST_DEVICE_REVOKE_ALL" -> "安全配置";
            default -> "系统";
        };
    }
}
