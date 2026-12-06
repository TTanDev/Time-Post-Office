package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import com.unseenletter.util.KeyGenerator;
import com.unseenletter.util.XssUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class LetterService {

    private static final Logger logger = LoggerFactory.getLogger(LetterService.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int MAX_IMAGE_COUNT = 5;
    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"
    );

    private final LetterMapper letterMapper;
    private final MailService mailService;
    private final AuditQueueService auditQueueService;
    private final OssService ossService;
    private final LetterCacheService letterCacheService;
    private final SystemConfigService systemConfigService;

    @Value("${app.letter-key-prefix}")
    private String letterKeyPrefix;

    @Value("${aliyun.oss.host}")
    private String ossHost;

    @Value("${aliyun.oss.upload-endpoint}")
    private String ossUploadEndpoint;

    /** 用户可见的联系邮箱，取自 admin.alert-email，不在代码里写死 */
    @Value("${admin.alert-email}")
    private String contactEmail;

    /** 站点域名，邮件里的官网链接用它拼，取自 site.domain */
    @Value("${site.domain}")
    private String siteDomain;

    public LetterService(LetterMapper letterMapper, MailService mailService, AuditQueueService auditQueueService,
                         OssService ossService, LetterCacheService letterCacheService,
                         SystemConfigService systemConfigService) {
        this.letterMapper = letterMapper;
        this.mailService = mailService;
        this.auditQueueService = auditQueueService;
        this.ossService = ossService;
        this.letterCacheService = letterCacheService;
        this.systemConfigService = systemConfigService;
    }

    public Letter submitLetter(Letter letter) {
        if (letter.getScheduledTime() == null) {
            throw new RuntimeException("请选择预约投递时间");
        }
        int minHours = systemConfigService.getDeliveryMinHours();
        if (letter.getScheduledTime().isBefore(LocalDateTime.now().plusHours(minHours))) {
            throw new RuntimeException("发送日期需晚于当前时间至少" + minHours + "小时");
        }

        // 严格校验 imageUrl：必须位于受控 OSS 目录、合法图片后缀、去重且不超过上限
        letter.setImageUrl(validateAndNormalizeImageUrls(letter.getImageUrl()));

        letter.setSenderName(XssUtil.escape(letter.getSenderName()));
        letter.setTitle(XssUtil.escape(letter.getTitle()));
        letter.setContent(XssUtil.escape(letter.getContent()));
        letter.setLetterKey(KeyGenerator.generateLetterKey(letterKeyPrefix));
        letter.setStatus(Letter.STATUS_PENDING);
        letter.setIsAdminNotified(0);
        letter.setIsFlagged(0);
        letter.setCreateTime(LocalDateTime.now());

        // 单条 INSERT 自动提交，立即释放数据库连接，避免 SMTP 阻塞占满连接池
        letterMapper.insert(letter);

        // 记录已落库，立刻入队审核
        auditQueueService.enqueueAudit(letter.getId());

        // 发送提交回执邮件（在数据库事务外执行，发送失败仅记日志不丢失已提交信件）
        try {
            Map<String, String> params = new HashMap<>();
            params.put("letterKey", letter.getLetterKey());
            params.put("targetEmail", XssUtil.escape(letter.getTargetEmail()));
            params.put("scheduledTime", letter.getScheduledTime().format(DATE_FORMATTER));
            params.put("siteUrl", "https://" + siteDomain);
            mailService.sendMail(letter.getUserEmail(), "submit_success", params);
        } catch (Exception e) {
            logger.warn("Submit success mail failed for letterKey={}: {}", letter.getLetterKey(), e.getMessage());
        }

        return letter;
    }

    private String validateAndNormalizeImageUrls(String rawImageUrl) {
        if (rawImageUrl == null || rawImageUrl.isBlank()) {
            return null;
        }
        String endpoint = ossUploadEndpoint.endsWith("/")
                ? ossUploadEndpoint.substring(0, ossUploadEndpoint.length() - 1)
                : ossUploadEndpoint;
        String dir = ossService.getDir() == null ? "" : ossService.getDir();
        if (dir.startsWith("/")) {
            dir = dir.substring(1);
        }
        String allowedPrefix = endpoint + "/" + dir;

        Set<String> normalized = new LinkedHashSet<>();
        for (String part : rawImageUrl.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            if (!trimmed.startsWith(allowedPrefix)
                    || trimmed.contains("..") || trimmed.contains("?") || trimmed.contains("#")) {
                throw new RuntimeException("图片地址不合法");
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            boolean validExt = ALLOWED_IMAGE_EXTENSIONS.stream().anyMatch(lower::endsWith);
            if (!validExt) {
                throw new RuntimeException("不支持的图片格式");
            }
            normalized.add(trimmed);
            if (normalized.size() > MAX_IMAGE_COUNT) {
                throw new RuntimeException("最多支持上传" + MAX_IMAGE_COUNT + "张图片");
            }
        }
        return normalized.isEmpty() ? null : String.join(",", normalized);
    }

    public Letter getLetterById(Long id) {
        return letterMapper.selectById(id);
    }

    public Letter queryByKey(String key) {
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Letter::getLetterKey, key);
        return letterMapper.selectOne(wrapper);
    }

    public Map<String, Object> queryLetterStatus(String key) {
        Map<String, Object> cached = letterCacheService.getFromQueryCache(key);
        if (cached != null) {
            return cached;
        }

        Letter letter = queryByKey(key);
        Map<String, Object> result = new HashMap<>();

        if (letter == null) {
            result.put("exists", false);
            result.put("message", "未找到该凭证码对应的信件");
            return result;
        }

        result.put("exists", true);
        result.put("status", letter.getStatus());
        result.put("key", letter.getLetterKey());

        switch (letter.getStatus()) {
            case Letter.STATUS_PENDING -> {
                result.put("message", "信件正在审核中，请耐心等待...");
            }
            case Letter.STATUS_APPROVED -> {
                result.put("title", letter.getTitle());
                result.put("scheduledTime", letter.getScheduledTime().format(DATE_FORMATTER));
                result.put("message", "信件已通过审核，将于 " + letter.getScheduledTime().format(DATE_FORMATTER) + " 投递");
            }
            case Letter.STATUS_DELIVERED -> {
                result.put("message", "信件已成功投递");
            }
            case Letter.STATUS_BLOCKED -> {
                result.put("message", "信件未通过审核");
            }
            case Letter.STATUS_FLAGGED -> {
                Integer secondReview = letter.getSecondReviewStatus();
                if (secondReview == null || secondReview == Letter.SECOND_REVIEW_NONE) {
                    if (letter.getScheduledTime().isBefore(LocalDateTime.now())) {
                        result.put("message", "信件二审未完成，已超过投递时间，无法投递");
                    } else {
                        result.put("message", "信件内容可能存在违规，需要等待二次审核后才可投递（若信件紧急，请联系管理员" + contactEmail + "）");
                    }
                } else if (secondReview == Letter.SECOND_REVIEW_APPROVED) {
                    result.put("title", letter.getTitle());
                    result.put("scheduledTime", letter.getScheduledTime().format(DATE_FORMATTER));
                    result.put("message", "信件已通过完全审核，将于 " + letter.getScheduledTime().format(DATE_FORMATTER) + " 投递");
                } else if (secondReview == Letter.SECOND_REVIEW_REJECTED) {
                    result.put("message", "信件未通过审核");
                }
            }
        }

        letterCacheService.putToQueryCache(key, result);
        return result;
    }

    public void invalidateQueryCache(String letterKey) {
        letterCacheService.invalidateQueryCache(letterKey);
    }

    public Page<Letter> listLetters(int page, int size, Integer status) {
        return listLetters(page, size, status, null);
    }

    public Page<Letter> listLetters(int page, int size, Integer status, String key) {
        return listLetters(page, size, status, key, null);
    }

    public Page<Letter> listLetters(int page, int size, Integer status, String key, String reason) {
        Page<Letter> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();

        if (status != null) {
            wrapper.eq(Letter::getStatus, status);
        }
        if (key != null && !key.trim().isEmpty()) {
            String keyword = key.trim();
            wrapper.and(w -> w.like(Letter::getLetterKey, keyword)
                    .or().like(Letter::getTitle, keyword)
                    .or().like(Letter::getSenderName, keyword)
                    .or().like(Letter::getTargetEmail, keyword));
        }
        if (reason != null && !reason.trim().isEmpty()) {
            wrapper.like(Letter::getAuditReason, reason.trim());
        }

        wrapper.orderByDesc(Letter::getCreateTime);
        return letterMapper.selectPage(pageParam, wrapper);
    }

    @Transactional
    public boolean auditLetter(Long letterId, Integer status) {
        Letter letter = letterMapper.selectById(letterId);
        if (letter == null) {
            return false;
        }
        // 已投递的信件不允许被审核接口改回其他状态
        if (letter.getStatus() != null && letter.getStatus() == Letter.STATUS_DELIVERED) {
            logger.warn("Audit not allowed on delivered letter: letterId={}", letterId);
            return false;
        }

        letter.setStatus(status);
        letter.setAuditTime(LocalDateTime.now());
        letterMapper.updateById(letter);
        invalidateQueryCache(letter.getLetterKey());
        return true;
    }

    /**
     * 二审操作
     * @param letterId 信件ID
     * @param secondReviewStatus 二审状态：1-通过, 2-不通过
     * @return 是否成功
     */
    @Transactional
    public boolean secondReview(Long letterId, Integer secondReviewStatus) {
        Letter letter = letterMapper.selectById(letterId);
        if (letter == null) {
            return false;
        }

        // 只有初审通过或被标记且未投递的信件才能进行二审
        if (letter.getStatus() != Letter.STATUS_APPROVED && letter.getStatus() != Letter.STATUS_FLAGGED) {
            logger.warn("Second review not allowed: letterId={}, status={}", letterId, letter.getStatus());
            return false;
        }

        letter.setSecondReviewStatus(secondReviewStatus);
        letter.setSecondReviewTime(LocalDateTime.now());

        // 被标记的信件二审通过后，状态改为已审批，以便进入投递流程
        if (letter.getStatus() == Letter.STATUS_FLAGGED && secondReviewStatus == Letter.SECOND_REVIEW_APPROVED) {
            letter.setStatus(Letter.STATUS_APPROVED);
            logger.info("Flagged letter approved by second review: letterId={}", letterId);
        }
        // 二审不通过，状态改为已拦截
        if (secondReviewStatus == Letter.SECOND_REVIEW_REJECTED) {
            letter.setStatus(Letter.STATUS_BLOCKED);
            logger.info("Letter rejected by second review: letterId={}", letterId);
        }
        letterMapper.updateById(letter);
        invalidateQueryCache(letter.getLetterKey());
        logger.info("Second review updated: letterId={}, secondReviewStatus={}", letterId, secondReviewStatus);
        return true;
    }

    @Transactional
    public boolean deleteLetter(Long letterId) {
        // 先删除数据库记录
        Letter letter = letterMapper.selectById(letterId);
        if (letter == null) {
            return false;
        }

        invalidateQueryCache(letter.getLetterKey());
        boolean deleted = letterMapper.deleteById(letterId) > 0;

        // 事务提交后再清理 OSS 图片，避免在事务内做网络 I/O；且校验目录前缀与跨信件引用
        if (deleted && letter.getImageUrl() != null && !letter.getImageUrl().isEmpty()) {
            String imageUrls = letter.getImageUrl();
            Runnable cleanupTask = () -> deleteUnreferencedOssImages(imageUrls);
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        cleanupTask.run();
                    }
                });
            } else {
                cleanupTask.run();
            }
        }

        return deleted;
    }

    private void deleteUnreferencedOssImages(String imageUrls) {
        String managedDir = ossService.getDir() == null ? "" : ossService.getDir();
        if (managedDir.startsWith("/")) {
            managedDir = managedDir.substring(1);
        }
        String[] urls = imageUrls.split(",");
        for (String url : urls) {
            String trimmed = url.trim();
            if (trimmed.isEmpty()) continue;
            try {
                String key = extractOssKey(trimmed);
                if (key == null || !key.startsWith(managedDir) || key.contains("..")) {
                    logger.warn("Skipped deleting out-of-scope OSS key: url={}", trimmed);
                    continue;
                }
                // 若仍有其他信件引用该图片 URL，则不删除对象
                LambdaQueryWrapper<Letter> refQuery = new LambdaQueryWrapper<>();
                refQuery.like(Letter::getImageUrl, trimmed);
                if (letterMapper.selectCount(refQuery) > 0) {
                    logger.info("Skipped deleting shared OSS image still referenced by other letters: key={}", key);
                    continue;
                }
                ossService.deleteObject(key);
                logger.info("Deleted OSS image: key={}", key);
            } catch (Exception e) {
                logger.warn("Failed to delete OSS image: url={}, error={}", trimmed, e.getMessage());
            }
        }
    }

    /**
     * 从URL中提取OSS key
     */
    private String extractOssKey(String url) {
        try {
            String prefix1 = ossUploadEndpoint.endsWith("/") ? ossUploadEndpoint : ossUploadEndpoint + "/";
            String prefix2 = ossHost.endsWith("/") ? ossHost : ossHost + "/";

            if (url.startsWith(prefix1)) {
                return url.substring(prefix1.length());
            } else if (url.startsWith(prefix2)) {
                return url.substring(prefix2.length());
            }
        } catch (Exception e) {
            logger.warn("Failed to extract OSS key from URL: {}", url);
        }
        return null;
    }
}
