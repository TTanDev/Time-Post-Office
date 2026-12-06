# 未见之信 · Time Post Office

> 一座写给未来的「时光邮局」：以信笺写下此刻的心事，附上一张照片，约定未来的某一天，由系统准时投递至收件人的邮箱。

[![Version](https://img.shields.io/badge/version-1.0.0-8B2E26.svg)](#)
[![Java](https://img.shields.io/badge/Java-17+-2C3E50.svg)](#)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-3D6B4F.svg)](#)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

---

## 核心特性

### 寄信与查信体验
- **旧日信笺一体化 SPA**：首页大厅、提笔写信、凭证查信三页合一，零构建依赖（Vue 3 CDN/本地静态引入），支持深浅纸面切换、全屏沉浸写作与平滑自定义光标。
- **定时投递引擎**：自定义未来投递时间（最小等待间隔可在后台动态配置），后台 30 秒级调度器幂等投递，并向寄件人发送送达回执。
- **凭证码追踪**：提交后生成唯一凭证码（如 `LETTER-XXXXXXXX`），支持在查信页通过图形验证追踪信件全生命周期（待审核 → 时光库保管 → 已投递 / 复核 / 拦截）。
- **图片直传 OSS**：前端向服务端申请单次唯一 `objectKey` + `x-oss-forbid-overwrite=true` 防覆盖签名直传阿里云 OSS，杜绝审核通过后被恶意替换。

### 内容安全与审核闭环
- **三层内容防线**：本地敏感词库（支持热更新）+ 阿里云 VIAPI 文本/图片异步队列审核（单线程限流 + 滞留补偿扫描）+ 人工二审复核。
- **人机校验与邮箱验证**：集成阿里云验证码 2.0 图形验证与 6 位邮箱验证码（大小写归一化、5 次错误失效、原子消费防并发重放）。
- **孤儿图片自动回收**：支持基于 OSS 清单（Inventory）定时清理超过保留期且未被数据库引用的孤儿图片对象。

### 后台治理与安全架构
- **隐蔽入口与统一 404 门禁**：管理后台不暴露公开登录页；未授权访问 `/admin*`、`/verify.html` 或路径规范化绕过变体均返回与任意不存在路径特征一致的 404 页面。
- **管理员双因素认证（MFA）**：支持 TOTP 身份验证器（自动生成二维码）、WebAuthn / Passkey 平台通行密钥、一次性 BCrypt 恢复码，以及可选的受信任设备管理。
- **全功能管理台**：信件审核/二审/批量管理、数据趋势统计与 CSV 异步导出、敏感词库、收件人邮箱黑名单、动态系统参数配置（即时生效无需重启）、站点公告与维护模式、登录日志与操作审计日志、JVM 与依赖服务健康监控。

---

## 技术栈

| 层级 | 技术选型 |
| :--- | :--- |
| **后端框架** | Java 17、Spring Boot 3.2.5、MyBatis-Plus 3.5.6 |
| **数据与缓存** | MySQL 8.0+、Caffeine 本地缓存 |
| **前端界面** | 原生 HTML / CSS / JS + Vue 3（无打包构建步骤，开箱即部署） |
| **云服务集成** | 阿里云 OSS（对象存储）、阿里云 VIAPI（文本/图片审核）、阿里云验证码 2.0、SMTP 邮件推送（兼容阿里云 DirectMail 及任意 SSL SMTP） |
| **配置加密** | Jasypt Spring Boot Starter 3.0.5（支持 `ENC(...)` 密文配置） |

---

## 目录结构

```text
.
├── config/
│   └── application.example.yml   # 生产环境外部配置模板（复制为 config/application.yml 使用）
├── src/main/
│   ├── java/com/unseenletter/
│   │   ├── config/               # 门禁 Filter、CORS、限流、调度线程池、全局异常处理、WebMvc
│   │   ├── controller/           # 寄信/查信、OSS 签名、管理后台、MFA、健康监控接口
│   │   ├── entity/               # MyBatis-Plus 实体类
│   │   ├── job/                  # 定时投递、每日报告、孤儿图片清理任务
│   │   ├── mapper/               # 数据访问层
│   │   ├── service/              # 审核队列、邮件、OSS、MFA/WebAuthn、动态配置等核心服务
│   │   └── util/                 # CBOR/TOTP/签名/限流/IP/XSS 工具类
│   └── resources/
│       ├── application.yml       # 默认配置（支持全环境变量覆盖）
│       ├── logback-spring.xml    # 日志滚动配置
│       └── templates/mail/       # 7 套 HTML 邮件模板
├── static/pages/                 # 前端静态页面与资源（index/admin/verify/404/js）
├── pom.xml                       # Maven 构建配置（v1.0.0）
├── schema.sql                    # MySQL 建表与默认配置初始化脚本
├── start.sh                      # Linux systemd 一键部署与启动脚本
└── LICENSE                       # MIT 开源协议
```

---

## 快速开始

### 1. 环境要求
- JDK 17+
- Maven 3.8+
- MySQL 8.0+
- 已开通的云服务账号：SMTP 发信邮箱、阿里云 OSS Bucket、阿里云 VIAPI 内容安全、阿里云验证码 2.0

### 2. 初始化数据库

```bash
mysql -u root -p < schema.sql
```

### 3. 准备配置文件

复制生产配置模板并填入真实参数：

```bash
cp config/application.example.yml config/application.yml
```

> `config/application.yml` 已在 `.gitignore` 中忽略，请勿提交到版本库。所有敏感配置项也支持通过环境变量或 Jasypt `ENC(...)` 密文注入。

### 4. 编译打包

```bash
mvn clean package -DskipTests
```

构建完成后将在 `target/` 目录生成 `unseen-letter-1.0.0.jar`。

### 5. 本地或服务器启动

**方式一：直接运行 JAR**

```bash
java -jar target/unseen-letter-1.0.0.jar \
  --spring.config.additional-location=optional:file:./config/ \
  --app.pages-dir=./static/pages/ \
  --app.log-dir=./Log
```

**方式二：Linux 生产环境（systemd 托管）**

将 `target/unseen-letter-1.0.0.jar`、`start.sh`、`config/application.yml` 与 `static/pages/`（重命名为 `pages/`）上传至服务器同一部署目录（如 `/www/unseen_letter/`），然后执行：

```bash
chmod +x start.sh
sudo JASYPT_PASSWORD="your_jasypt_password" SERVER_PORT=18080 ./start.sh
```

脚本会自动完成 swap 检查、systemd 服务注册、环境变量权限收敛（`chmod 600`）与 `/healthz` 健康探活。后续更新 JAR 或修改 `config/application.yml` 后，执行 `sudo systemctl restart unseen-letter` 即可生效。

---

## 关键配置说明

所有配置项均可在 `config/application.yml` 或对应环境变量中设置（优先级：`命令行参数 > config/application.yml > 环境变量 > JAR 内默认值`）：

| 配置路径 | 环境变量 | 说明 |
| :--- | :--- | :--- |
| `server.port` | `SERVER_PORT` | 服务监听端口（默认 `8080`） |
| `site.domain` | `SITE_DOMAIN` | 站点域名（不含协议，用于邮件链接与后台跳转） |
| `site.icp` / `site.psn` | `SITE_ICP` / `SITE_PSN` | 可选：ICP 备案号与公安联网备案号，留空则页脚不展示 |
| `cors.allowed-origins` | `CORS_ALLOWED_ORIGINS` | 允许跨域的来源域名（多个用逗号分隔） |
| `spring.datasource.*` | `DB_URL` / `DB_USER` / `DB_PASSWORD` | MySQL 连接信息 |
| `spring.mail.*` & `mail.from` | `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` | SSL SMTP 发信服务配置 |
| `aliyun.oss.*` | `OSS_ENDPOINT` / `OSS_BUCKET_NAME` / `OSS_UPLOAD_ENDPOINT` / `OSS_ACCESS_KEY_ID` / `OSS_ACCESS_KEY_SECRET` | 阿里云 OSS 对象存储配置 |
| `aliyun.viapi.*` | `VIAPI_ENDPOINT` / `VIAPI_REGION_ID` / `VIAPI_ACCESS_KEY_ID` / `VIAPI_ACCESS_KEY_SECRET` | 阿里云视觉智能内容审核配置 |
| `app.captcha.app-id` / `app-key` | `CAPTCHA_APP_ID` / `CAPTCHA_APP_KEY` | 阿里云验证码 2.0 凭证（前端自动拉取 `app-id`，无需改 HTML） |
| `app.letter-key-prefix` | `LETTER_KEY_PREFIX` | 凭证码前缀（默认 `LETTER`） |
| `admin.key` | `ADMIN_KEY` | 管理员登录密钥（在查信页输入即可触发登录） |
| `admin.alert-email` | `ADMIN_ALERT_EMAIL` | 登录提醒、每日报告与资源告警收件邮箱（留空则跳过告警发送） |
| `admin.mfa.enabled` | `MFA_ENABLED` | 管理员二次验证总开关（默认 `true`） |
| `jasypt.encryptor.password` | `JASYPT_PASSWORD` | Jasypt 加密主口令（用于解密配置中的 `ENC(...)` 值） |

### 敏感配置 Jasypt 加密示例

如果希望配置文件中不出现明文密钥，可使用 Jasypt CLI 对敏感值加密后写入 `ENC(...)`：

```bash
java -cp jasypt-1.9.3.jar org.jasypt.intf.cli.JasyptPBEStringEncryptionCLI \
  input="your_plain_secret" \
  password="your_jasypt_password" \
  algorithm=PBEWITHHMACSHA512ANDAES_256 \
  ivGeneratorClassName=org.jasypt.iv.RandomIvGenerator
```

---

## 管理员登录与 MFA 指南

1. 在 `config/application.yml` 中配置高强度的 `admin.key`。
2. 打开站点 **查信页（`/query`）**，在凭证码输入框中输入 `admin.key` 并通过图形验证。
3. 首次登录成功后，系统会签发 HttpOnly Cookie 与短期会话令牌并跳转至 `/admin`。
4. 建议立即前往后台 **安全配置** 绑定 TOTP 身份验证器或 Passkey 通行密钥，并生成离线保存 **一次性恢复码**。
5. 若不慎丢失所有 MFA 设备，可在服务器配置中临时设置 `admin.mfa.enabled: false` 并重启服务以应急恢复。

---

## Nginx 反向代理参考

生产环境建议通过 Nginx 终止 HTTPS 并将流量反向代理至后端端口（例如 `127.0.0.1:18080`）：

```nginx
server {
    listen 443 ssl http2;
    server_name example.com;

    ssl_certificate     /path/to/fullchain.pem;
    ssl_certificate_key /path/to/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:18080;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

> 后端 `IpUtil` 仅在连接来自本机或内网反代时采信 `X-Forwarded-For` / `X-Real-IP`，请勿将后端端口直接暴露到公网。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎自由使用、二次开发与贡献。
