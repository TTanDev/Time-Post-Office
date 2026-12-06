package com.unseenletter.controller;

import com.unseenletter.service.OssService;
import com.unseenletter.service.SiteConfigService;
import com.unseenletter.util.IpUtil;
import com.unseenletter.util.RateLimiter;
import com.unseenletter.util.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/oss")
public class OssController {

    private static final Logger logger = LoggerFactory.getLogger(OssController.class);

    private final OssService ossService;
    private final SiteConfigService siteConfigService;
    private final RateLimiter ossSignatureRateLimiter;

    public OssController(OssService ossService, SiteConfigService siteConfigService,
                         RateLimiter ossSignatureRateLimiter) {
        this.ossService = ossService;
        this.siteConfigService = siteConfigService;
        this.ossSignatureRateLimiter = ossSignatureRateLimiter;
    }

    @GetMapping("/signature")
    public Result<OssService.SignatureResponse> getSignature(
            @RequestParam(value = "ext", required = false) String ext,
            HttpServletRequest request) {
        if (siteConfigService.isMaintenanceMode()) {
            return Result.error(siteConfigService.getMaintenanceNotice());
        }
        String clientIp = IpUtil.getClientIp(request);
        if (!ossSignatureRateLimiter.tryAcquire(clientIp)) {
            return Result.error("请求过于频繁，请稍后再试");
        }
        try {
            OssService.SignatureResponse response = ossService.getSignature(ext);
            return Result.success(response);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            logger.error("Failed to generate OSS signature: {}", e.getMessage(), e);
            return Result.error("获取上传签名失败，请稍后重试");
        }
    }
}
