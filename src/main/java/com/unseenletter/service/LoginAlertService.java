package com.unseenletter.service;

import com.unseenletter.util.XssUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

@Service
public class LoginAlertService {

    private static final Logger logger = LoggerFactory.getLogger(LoginAlertService.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final IpLocationService ipLocationService;
    private final MailService mailService;

    @Value("${admin.alert-email:}")
    private String alertEmail;

    public LoginAlertService(IpLocationService ipLocationService, MailService mailService) {
        this.ipLocationService = ipLocationService;
        this.mailService = mailService;
    }

    @Async
    public void sendLoginAlert(String clientIp, String method) {
        if (alertEmail == null || alertEmail.isBlank()) {
            logger.debug("Login alert skipped: admin.alert-email is not configured");
            return;
        }
        try {
            IpLocationService.IpLocation location = ipLocationService.getLocation(clientIp);

            String locationStr = location.country();
            if (!"未知".equals(location.prov())) {
                locationStr += " " + location.prov();
            }
            if (!"未知".equals(location.city()) && !location.city().equals(location.prov())) {
                locationStr += " " + location.city();
            }
            if (!"未知".equals(location.area())) {
                locationStr += " " + location.area();
            }

            Map<String, String> params = new HashMap<>();
            params.put("loginTime", LocalDateTime.now().format(DATE_FORMATTER));
            params.put("ip", XssUtil.escape(location.ip()));
            params.put("location", XssUtil.escape(locationStr));
            params.put("isp", XssUtil.escape(location.isp()));
            params.put("method", XssUtil.escape(method == null || method.isBlank() ? "未启用二次验证" : method));

            mailService.sendMail(alertEmail, "admin_login_alert", params);
        } catch (Exception e) {
            logger.warn("Failed to send login alert: {}", e.getMessage());
        }
    }
}
