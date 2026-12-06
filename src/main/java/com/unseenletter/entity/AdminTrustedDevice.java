package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 受信任设备（记住此设备 30 天），仅跳过二次验证，不跳过凭证码。
 */
@Data
@TableName("admin_trusted_device")
public class AdminTrustedDevice {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String tokenHash;

    private String uaHash;

    /** 由 User-Agent 推断的设备描述，如「macOS · Chrome」 */
    private String uaLabel;

    private LocalDateTime expiresAt;

    private LocalDateTime lastUsedAt;

    private LocalDateTime createdAt;
}
