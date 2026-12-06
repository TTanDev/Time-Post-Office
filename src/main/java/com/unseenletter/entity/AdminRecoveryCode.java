package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一次性恢复码，BCrypt 哈希存储。
 */
@Data
@TableName("admin_recovery_code")
public class AdminRecoveryCode {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String codeHash;

    private LocalDateTime usedAt;

    private LocalDateTime createdAt;
}
