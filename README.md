# 未见之信 · Time Post Office

> 一座写给未来的「时光邮局」：以信笺写下此刻的心事，附上一张照片，约定未来的某一天，由系统准时投递至收件人的邮箱。

[![Version](https://img.shields.io/badge/version-2.0.0-8B2E26.svg)](#)
[![Docker](https://img.shields.io/badge/Docker-Ready-2496ED.svg)](#)
[![Java](https://img.shields.io/badge/Java-17+-2C3E50.svg)](#)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-3D6B4F.svg)](#)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

---

## 核心特性

### 寄信与查信体验
- **旧日信笺一体化 SPA**：首页大厅、提笔写信、凭证查信三页合一，零构建依赖（Vue 3 本地静态引入），支持深浅纸面切换、全屏沉浸写作与平滑自定义光标。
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
| **运行与部署** | Docker、Docker Compose（多阶段构建 + Alpine JRE 17） |
| **后端框架** | Java 17、Spring Boot 3.2.5、MyBatis-Plus 3.5.6 |
| **数据与缓存** | MySQL 8.0+、Caffeine 本地缓存 |
| **前端界面** | 原生 HTML / CSS / JS + Vue 3（静态目录挂载，修改即生效） |
| **云服务集成** | 阿里云 OSS（对象存储）、阿里云 VIAPI（文本/图片审核）、阿里云验证码 2.0、SMTP 邮件推送（兼容阿里云 DirectMail 及任意 SSL SMTP） |
| **配置加密** | Jasypt Spring Boot Starter 3.0.5（支持 `ENC(...)` 密文配置） |

---

## 目录结构

```text
.
├── Dockerfile                    # 多阶段镜像构建（Maven 构建 + JRE 17 Alpine 运行时）
├── docker-compose.yml            # Docker Compose 一键编排（app + mysql:8.0）
├── .env.example                  # 容器环境变量模板
├── config/
│   └── application.example.yml   # 外部配置模板（复制为 config/application.yml 后挂载进容器）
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
├── static/pages/                 # 前端静态页面与资源（挂载至容器 /app/pages）
├── pom.xml                       # Maven 构建配置（v2.0.0）
├── schema.sql                    # MySQL 建表与默认配置初始化脚本（首次启动自动导入）
└── LICENSE                       # MIT 开源协议
```

---

## 快速开始（Docker）

### 1. 环境要求
- Docker 24+ 与 Docker Compose v2+
- 已开通的云服务账号：SMTP 发信邮箱、阿里云 OSS Bucket、阿里云 VIAPI 内容安全、阿里云验证码 2.0

### 2. 准备配置文件与环境变量

```bash
# 1. 复制环境变量模板并修改端口、数据库密码与 Jasypt 密钥
cp .env.example .env

# 2. 复制应用配置模板并填入真实云服务与站点参数
cp config/application.example.yml config/application.yml
```

> `.env` 与 `config/application.yml` 均已在 `.gitignore` 中忽略，请勿提交到版本库。敏感项支持通过 Jasypt `ENC(...)` 密文注入。

### 3. 一键构建并启动

```bash
docker compose up -d --build
```

首次启动会自动完成：
1. 拉起 `mysql:8.0` 并自动执行 `schema.sql` 初始化库表与默认参数；
2. 通过多阶段 `Dockerfile` 编译并构建应用镜像；
3. 挂载 `./config`、`./static/pages`、`./logs` 启动应用容器。

### 4. 验证与日常运维

```bash
# 查看容器状态（等待 app 变为 healthy）
docker compose ps

# 查看实时日志
docker compose logs -f app

# 健康检查
curl http://127.0.0.1:8080/healthz

# 修改 config/application.yml 后重启生效（无需重新构建镜像）
docker compose restart app

# 更新代码后重建并滚动重启
docker compose up -d --build app
```

> 前端静态页面通过 `./static/pages:/app/pages:ro` 挂载进容器，修改 HTML/JS 后直接生效，无需重建镜像或重启容器。

---

## 关键配置说明

所有配置项均可在 `config/application.yml` 或环境变量中设置（优先级：`命令行参数 > config/application.yml > 环境变量 > 镜像内默认值`）：

| 配置路径 | 环境变量 | 说明 |
| :--- | :--- | :--- |
| `server.port` | `SERVER_PORT` | 服务监听端口（默认 `8080`） |
| `site.domain` | `SITE_DOMAIN` | 站点域名（不含协议，用于邮件链接与后台跳转） |
| `site.icp` / `site.psn` | `SITE_ICP` / `SITE_PSN` | 可选：ICP 备案号与公安联网备案号，留空则页脚不展示 |
| `cors.allowed-origins` | `CORS_ALLOWED_ORIGINS` | 允许跨域的来源域名（多个用逗号分隔） |
| `spring.datasource.*` | `DB_URL` / `DB_USER` / `DB_PASSWORD` | MySQL 连接信息（默认连接 Compose 内 `mysql` 服务） |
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
5. 若不慎丢失所有 MFA 设备，可在 `config/application.yml` 中临时设置 `admin.mfa.enabled: false` 并执行 `docker compose restart app` 应急恢复。

---

## Nginx 反向代理参考

生产环境建议通过 Nginx 终止 HTTPS 并将流量反向代理至容器端口（例如 `127.0.0.1:8080`）：

```nginx
server {
    listen 443 ssl http2;
    server_name example.com;

    ssl_certificate     /path/to/fullchain.pem;
    ssl_certificate_key /path/to/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

> 后端 `IpUtil` 仅在连接来自本机或内网反代（含 Docker 内网网段）时采信 `X-Forwarded-For` / `X-Real-IP`，请勿将应用端口直接暴露到公网。

---

## 更新日志（Changelog）

### v2.0.0（2026-12-06）
- **全面 Docker 容器化**：新增多阶段构建 `Dockerfile`（Maven 3.9 + Alpine JRE 17 非 root 运行时）、`docker-compose.yml`（一键编排 `app` + `mysql:8.0`）与 `.env.example`，实现开箱即用的一键部署。
- **移除单机脚本部署**：彻底移除旧版裸机 `start.sh` 启动脚本与单 JAR 手动启动方式，统一为纯容器化部署架构。
- **数据库自动初始化**：MySQL 容器首次启动自动挂载并执行 `schema.sql` 完成建库、建表与默认配置写入。
- **外部挂载与健康检查**：统一通过 `/app/config`、`/app/pages`、`/app/logs` 挂载配置、前端页面与日志目录，内置基于 `/healthz` 的容器 `HEALTHCHECK`。

### v1.0.0（2026-12-06）
- **首个开源稳定版发布**：推出「旧日信笺」一体化 Vue 3 SPA（首页 / 写信 / 查信三页合一、深浅纸面切换、平滑自定义光标）。
- **完整时光邮局链路**：支持定时投递调度、凭证码全生命周期追踪、OSS 单次唯一 Key 防覆盖直传、孤儿图片清单自动回收。
- **内容安全与后台治理**：本地敏感词库 + 阿里云 VIAPI 文本/图片异步审核队列 + 人工二审；统一 404 隐蔽门禁与 TOTP / WebAuthn（Passkey）/ 一次性恢复码双因素认证；系统参数动态生效与全配置外置化。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎自由使用、二次开发与贡献。
