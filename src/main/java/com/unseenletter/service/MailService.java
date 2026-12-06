package com.unseenletter.service;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class MailService {

    private static final Logger logger = LoggerFactory.getLogger(MailService.class);
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
    private static final String SMTP_TIMEOUT_MS = "10000";

    @Value("${spring.mail.host}")
    private String smtpHost;

    @Value("${spring.mail.port}")
    private int smtpPort;

    @Value("${spring.mail.username}")
    private String smtpUser;

    @Value("${spring.mail.password}")
    private String smtpPass;

    @Value("${mail.from}")
    private String fromEmail;

    private Session session;
    private Transport transport;
    private final Object transportLock = new Object();
    private final AtomicLong successCount = new AtomicLong();
    private final AtomicLong failureCount = new AtomicLong();
    private volatile LocalDateTime lastSuccessTime;
    private volatile LocalDateTime lastFailureTime;

    @PostConstruct
    public void init() {
        System.setProperty("mail.mime.splitlongparameters", "false");

        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.host", smtpHost);
        props.put("mail.smtp.port", String.valueOf(smtpPort));
        props.put("mail.smtp.ssl.enable", "true");
        props.put("mail.smtp.ssl.trust", smtpHost);
        props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory");
        props.put("mail.smtp.socketFactory.port", String.valueOf(smtpPort));
        props.put("mail.smtp.socketFactory.fallback", "false");
        props.put("mail.smtp.connectiontimeout", SMTP_TIMEOUT_MS);
        props.put("mail.smtp.timeout", SMTP_TIMEOUT_MS);
        props.put("mail.smtp.writetimeout", SMTP_TIMEOUT_MS);
        props.put("mail.smtp.from", fromEmail);
        props.put("mail.user", smtpUser);
        props.put("mail.password", smtpPass);

        this.session = Session.getInstance(props, new jakarta.mail.Authenticator() {
            @Override
            protected jakarta.mail.PasswordAuthentication getPasswordAuthentication() {
                return new jakarta.mail.PasswordAuthentication(smtpUser, smtpPass);
            }
        });

        logger.info("MailService initialized: host={}:{}", smtpHost, smtpPort);
    }

    @PreDestroy
    public void destroy() {
        closeTransport();
        logger.info("MailService shutdown");
    }

    private Transport getTransport() throws MessagingException {
        if (transport == null || !transport.isConnected()) {
            transport = session.getTransport("smtp");
            transport.connect(smtpHost, smtpPort, smtpUser, smtpPass);
            logger.info("SMTP transport connected");
        }
        return transport;
    }

    private void closeTransport() {
        synchronized (transportLock) {
            if (transport != null) {
                try {
                    transport.close();
                } catch (Exception ignored) {
                }
                transport = null;
            }
        }
    }

    public void sendMail(String to, String templateId, Map<String, String> params) {
        try {
            String htmlContent = loadAndRenderTemplate(templateId, params);

            String messageID = "<" + UUID.randomUUID() + "@" +
                    fromEmail.split("@")[1] + ">";

            MimeMessage message = new MimeMessage(session) {
                @Override
                protected void updateMessageID() throws MessagingException {
                    setHeader("Message-ID", messageID);
                }
            };

            message.setFrom(new InternetAddress(fromEmail, "未见之信"));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
            message.setSubject(getSubjectForTemplate(templateId), "UTF-8");

            MimeMultipart multipart = new MimeMultipart("alternative");
            MimeBodyPart htmlPart = new MimeBodyPart();
            htmlPart.setContent(htmlContent, "text/html;charset=UTF-8");
            multipart.addBodyPart(htmlPart);
            message.setContent(multipart);

            message.saveChanges();

            synchronized (transportLock) {
                Transport t = getTransport();
                try {
                    t.sendMessage(message, message.getAllRecipients());
                } catch (MessagingException e) {
                    // 连接可能断了，重连一次
                    logger.warn("SMTP send failed, reconnecting: {}", e.getMessage());
                    closeTransport();
                    getTransport().sendMessage(message, message.getAllRecipients());
                }
            }

            logger.info("Mail sent: to={}, templateId={}", to, templateId);
            successCount.incrementAndGet();
            lastSuccessTime = LocalDateTime.now();
        } catch (Exception e) {
            failureCount.incrementAndGet();
            lastFailureTime = LocalDateTime.now();
            logger.error("Mail send failed: to={}, templateId={}", to, templateId, e);
            closeTransport();
            String cause = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
            throw new RuntimeException("邮件发送失败: " + (cause != null ? cause : "请联系管理员"), e);
        }
    }

    public Map<String, Object> getMetrics() {
        long success = successCount.get();
        long failure = failureCount.get();
        long total = success + failure;
        Map<String, Object> metrics = new HashMap<>();
        metrics.put("configured", smtpHost != null && !smtpHost.isBlank()
                && smtpUser != null && !smtpUser.isBlank()
                && fromEmail != null && !fromEmail.isBlank());
        boolean connected;
        synchronized (transportLock) {
            connected = transport != null && transport.isConnected();
        }
        metrics.put("connected", connected);
        metrics.put("successCount", success);
        metrics.put("failureCount", failure);
        metrics.put("totalCount", total);
        metrics.put("successRate", total == 0 ? 0.0 : Math.round(success * 10000.0 / total) / 100.0);
        metrics.put("lastSuccessTime", lastSuccessTime);
        metrics.put("lastFailureTime", lastFailureTime);
        return metrics;
    }

    private String loadAndRenderTemplate(String templateId, Map<String, String> params) throws IOException {
        String templatePath = "templates/mail/" + templateId + ".html";
        ClassPathResource resource = new ClassPathResource(templatePath);
        String template;
        try (var is = resource.getInputStream()) {
            template = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        if (params == null || params.isEmpty()) {
            return template;
        }
        // 单遍扫描替换，避免用户内容中的 {imageHtml} 等字面量被后续循环二次展开
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder rendered = new StringBuilder(template.length() + 128);
        while (matcher.find()) {
            String key = matcher.group(1);
            if (params.containsKey(key)) {
                String value = params.get(key);
                matcher.appendReplacement(rendered, Matcher.quoteReplacement(value == null ? "" : value));
            } else {
                matcher.appendReplacement(rendered, Matcher.quoteReplacement(matcher.group(0)));
            }
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }

    private String getSubjectForTemplate(String templateId) {
        return switch (templateId) {
            case "verify_code" -> "[未见之信]验证码服务";
            case "submit_success" -> "[未见之信]开始审核通知";
            case "final_delivery" -> "[未见之信]请查收您的信封";
            case "sender_notify" -> "[未见之信]您的信封已投递";
            case "admin_login_alert" -> "[未见之信]管理员登录提醒";
            case "daily_report" -> "[未见之信]每日信件报告";
            case "resource_alert" -> "[未见之信]生产环境资源压力告警";
            default -> "[未见之信]系统通知";
        };
    }
}
