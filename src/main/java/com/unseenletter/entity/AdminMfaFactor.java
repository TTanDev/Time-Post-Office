package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理员二次验证因子：TOTP 或 WebAuthn（通行密钥）。
 */
@Data
@TableName("admin_mfa_factor")
public class AdminMfaFactor {

    public static final String TYPE_TOTP = "TOTP";
    public static final String TYPE_WEBAUTHN = "WEBAUTHN";

    @TableId(type = IdType.AUTO)
    private Long id;

    private String type;

    private String name;

    /** TOTP 密钥（Jasypt 密文） */
    private String secretEnc;

    private String credentialId;

    private String publicKey;

    private Long signCount;

    private String aaguid;

    private String transports;

    /** 0-待确认 1-已启用 */
    private Integer enabled;

    /** 上次成功验证使用的时间步，防重放 */
    private Long lastTotpStep;

    private LocalDateTime lastUsedAt;

    private LocalDateTime createdAt;
}
