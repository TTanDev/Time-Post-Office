CREATE DATABASE IF NOT EXISTS unseen_letter
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE unseen_letter;

-- ============================================================
-- 信件表
-- ============================================================
DROP TABLE IF EXISTS letters;

CREATE TABLE letters (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT 'Primary Key ID',
    letter_key VARCHAR(20) NOT NULL UNIQUE COMMENT 'Unique Letter Key (Format: PREFIX-8 random uppercase alphanumeric)',
    sender_name VARCHAR(100) NOT NULL COMMENT 'Sender Name',
    target_email VARCHAR(255) NOT NULL COMMENT 'Target Receiver Email',
    user_email VARCHAR(255) NOT NULL COMMENT 'User Email (for receipt)',
    title VARCHAR(255) NOT NULL COMMENT 'Letter Title',
    content LONGTEXT NOT NULL COMMENT 'Letter Content (Plain Text)',
    image_url VARCHAR(2000) NULL COMMENT 'OSS Image URL(s), comma-separated',
    scheduled_time DATETIME NOT NULL COMMENT 'Scheduled Delivery Time',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'Creation Time',
    status TINYINT NOT NULL DEFAULT 0 COMMENT 'Status: 0-Pending, 1-Approved, 2-Delivered, 3-Blocked, 4-Flagged',
    is_admin_notified TINYINT NOT NULL DEFAULT 0 COMMENT 'Admin Notified: 0-No, 1-Yes',
    is_flagged TINYINT NOT NULL DEFAULT 0 COMMENT 'Ever Flagged by AI Audit: 0-No, 1-Yes (persists after second review)',
    audit_reason VARCHAR(500) NULL COMMENT 'Audit Reject Reason',
    second_review_status TINYINT NOT NULL DEFAULT 0 COMMENT 'Second Review Status: 0-None, 1-Approved, 2-Rejected',
    audit_time DATETIME NULL COMMENT 'First Audit Completion Time',
    second_review_time DATETIME NULL COMMENT 'Second Review Completion Time',
    delivered_time DATETIME NULL COMMENT 'Actual Delivery Time',
    INDEX idx_status_scheduled (status, scheduled_time),
    INDEX idx_status_create (status, create_time),
    INDEX idx_create_flagged (create_time, is_flagged),
    INDEX idx_flagged (is_flagged),
    INDEX idx_audit_time (audit_time),
    INDEX idx_second_review_time (second_review_time),
    INDEX idx_delivered_time (delivered_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Letter Info Table';


-- ============================================================
-- 管理员登录日志表
-- ============================================================
DROP TABLE IF EXISTS admin_login_log;

CREATE TABLE admin_login_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT 'Primary Key ID',
    login_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'Login Time',
    ip VARCHAR(50) NOT NULL COMMENT 'Client IP Address',
    device_type VARCHAR(50) NOT NULL COMMENT 'Device Type: PC/Android/iPad/iPhone/Unknown',
    INDEX idx_login_time (login_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Admin Login Log (append-only, no API for modify/delete)';


-- ============================================================
-- 系统参数配置表
-- ============================================================
DROP TABLE IF EXISTS system_config;

CREATE TABLE system_config (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    config_key VARCHAR(100) NOT NULL UNIQUE COMMENT '配置键',
    config_value VARCHAR(500) NOT NULL COMMENT '配置值',
    description VARCHAR(200) NULL COMMENT '配置说明',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统参数配置表';

-- 初始化默认配置
INSERT INTO system_config (config_key, config_value, description) VALUES
('delivery_min_hours', '3', '投递时间限制（小时）：信件投递时间需晚于当前时间至少N小时'),
('audit_qps_limit', '4', '审核API每秒请求限制'),
('verify_code_expire', '300', '验证码有效期（秒）'),
('verify_code_interval', '60', '验证码发送间隔（秒）'),
('submit_rate_limit', '10', '提交接口限流：每窗口最大请求数'),
('submit_rate_window', '60', '提交接口限流：窗口时长（秒）'),
('query_rate_limit', '30', '查询接口限流：每窗口最大请求数'),
('query_rate_window', '60', '查询接口限流：窗口时长（秒）');


-- ============================================================
-- 敏感词管理表
-- ============================================================
DROP TABLE IF EXISTS sensitive_word;

CREATE TABLE sensitive_word (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    word VARCHAR(100) NOT NULL COMMENT '敏感词',
    category VARCHAR(50) NOT NULL DEFAULT 'general' COMMENT '分类：general-通用, politics-政治, porn-色情, ad-广告',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：0-禁用, 1-启用',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_active_category (is_active, category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='敏感词管理表';


-- ============================================================
-- 管理员操作日志表
-- ============================================================
DROP TABLE IF EXISTS admin_operation_log;

CREATE TABLE admin_operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    operation_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
    operation_type VARCHAR(50) NOT NULL COMMENT '操作类型：audit-审核, second_review-二审, delete-删除, config-配置变更, sensitive_word-敏感词操作, blacklist-黑名单操作',
    operator VARCHAR(100) NOT NULL DEFAULT '管理员' COMMENT '操作者',
    target_id BIGINT NULL COMMENT '操作目标ID（信件ID、配置ID等）',
    resource_type VARCHAR(50) NULL COMMENT '资源类型',
    resource_key VARCHAR(100) NULL COMMENT '资源标识',
    detail VARCHAR(500) NULL COMMENT '操作详情',
    result VARCHAR(20) NOT NULL DEFAULT 'success' COMMENT '操作结果：success-成功, failed-失败',
    ip VARCHAR(50) NULL COMMENT '操作IP',
    INDEX idx_time_type (operation_time, operation_type),
    INDEX idx_result (result)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理员操作日志表';


-- ============================================================
-- 站点配置表
-- ============================================================
DROP TABLE IF EXISTS site_config;

CREATE TABLE site_config (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    config_key VARCHAR(100) NOT NULL UNIQUE COMMENT '配置键',
    config_value TEXT NOT NULL COMMENT '配置值',
    description VARCHAR(200) NULL COMMENT '配置说明',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站点配置表';

-- 初始化默认配置
INSERT INTO site_config (config_key, config_value, description) VALUES
('maintenance_mode', '0', '维护模式：0-关闭, 1-开启'),
('maintenance_notice', '系统维护中，暂时无法提交信件，请稍后再试。', '维护模式公告内容'),
('site_notice', '', '站点公告内容（为空则不显示）');


-- ============================================================
-- 收件人黑名单表
-- ============================================================
DROP TABLE IF EXISTS email_blacklist;

CREATE TABLE email_blacklist (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    email_pattern VARCHAR(255) NOT NULL COMMENT '邮箱匹配模式（支持精确匹配和通配符，如 *@spam.com）',
    reason VARCHAR(200) NULL COMMENT '加入原因',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：0-禁用, 1-启用',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_active (is_active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='收件人黑名单表';


-- ============================================================
-- 管理员二次验证：验证因子
-- ============================================================
DROP TABLE IF EXISTS admin_mfa_factor;

CREATE TABLE admin_mfa_factor (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    type VARCHAR(16) NOT NULL COMMENT '因子类型：TOTP / WEBAUTHN',
    name VARCHAR(64) NOT NULL COMMENT '展示名称',
    secret_enc VARCHAR(255) NULL COMMENT 'TOTP 密钥（Jasypt 密文）',
    credential_id VARCHAR(512) NULL COMMENT 'WebAuthn 凭据 ID',
    public_key TEXT NULL COMMENT 'WebAuthn 公钥（COSE Base64）',
    sign_count BIGINT NOT NULL DEFAULT 0 COMMENT 'WebAuthn 签名计数器',
    aaguid VARCHAR(64) NULL COMMENT 'WebAuthn 认证器 AAGUID',
    transports VARCHAR(128) NULL COMMENT 'WebAuthn transports',
    enabled TINYINT NOT NULL DEFAULT 0 COMMENT '是否启用：0-待确认, 1-已启用',
    last_totp_step BIGINT NULL COMMENT '上次成功的时间步（防重放）',
    last_used_at DATETIME NULL COMMENT '最近使用时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_enabled (enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理员二次验证因子表';

-- ============================================================
-- 管理员二次验证：一次性恢复码
-- ============================================================
DROP TABLE IF EXISTS admin_recovery_code;

CREATE TABLE admin_recovery_code (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code_hash VARCHAR(100) NOT NULL COMMENT 'BCrypt 哈希',
    used_at DATETIME NULL COMMENT '使用时间，为空表示未使用',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_used (used_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理员恢复码表';

-- ============================================================
-- 管理员二次验证：受信任设备（记住此设备，默认不启用）
-- ============================================================
DROP TABLE IF EXISTS admin_trusted_device;

CREATE TABLE admin_trusted_device (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    token_hash CHAR(64) NOT NULL COMMENT '令牌 SHA-256',
    ua_hash CHAR(64) NULL COMMENT 'User-Agent 哈希',
    ua_label VARCHAR(64) NULL COMMENT '设备描述，由 User-Agent 推断',
    expires_at DATETIME NOT NULL COMMENT '过期时间',
    last_used_at DATETIME NULL COMMENT '最近使用时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_token (token_hash),
    INDEX idx_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理员受信任设备表';
