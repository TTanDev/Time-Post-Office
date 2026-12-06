package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import com.unseenletter.util.XssUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class LetterDeliveryService {

    private static final Logger logger = LoggerFactory.getLogger(LetterDeliveryService.class);
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final LetterMapper letterMapper;
    private final MailService mailService;
    private final LetterCacheService letterCacheService;

    public LetterDeliveryService(LetterMapper letterMapper, MailService mailService,
                                  LetterCacheService letterCacheService) {
        this.letterMapper = letterMapper;
        this.mailService = mailService;
        this.letterCacheService = letterCacheService;
    }

    public List<Letter> getLettersToDeliver() {
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Letter::getStatus, Letter.STATUS_APPROVED);
        wrapper.le(Letter::getScheduledTime, LocalDateTime.now());
        // 排除二审不通过的信件
        wrapper.and(w -> w.isNull(Letter::getSecondReviewStatus)
                .or().ne(Letter::getSecondReviewStatus, Letter.SECOND_REVIEW_REJECTED));
        wrapper.orderByAsc(Letter::getScheduledTime);
        wrapper.last("LIMIT 50");
        return letterMapper.selectList(wrapper);
    }

    public void deliverLetter(Letter letter) {
        Map<String, String> params = new HashMap<>();
        params.put("senderName", letter.getSenderName());
        params.put("title", letter.getTitle());
        params.put("content", letter.getContent());
        params.put("createTime", letter.getCreateTime().format(DATE_FORMATTER));
        params.put("imageHtml", buildImageHtml(letter.getImageUrl()));

        // 1. 先发送正本给收件人（不在事务内持有 DB 连接）
        mailService.sendMail(letter.getTargetEmail(), "final_delivery", params);

        // 2. 正本发送成功后立即条件更新为已投递，避免后续通知失败导致重复投递
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<Letter> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(Letter::getId, letter.getId())
                .eq(Letter::getStatus, Letter.STATUS_APPROVED)
                .set(Letter::getStatus, Letter.STATUS_DELIVERED)
                .set(Letter::getDeliveredTime, now);
        letterMapper.update(null, updateWrapper);
        letterCacheService.invalidateQueryCache(letter.getLetterKey());

        // 3. 发件人回执通知隔离异常，不影响已投递状态
        if (letter.getUserEmail() != null && !letter.getTargetEmail().equals(letter.getUserEmail())) {
            try {
                Map<String, String> notifyParams = new HashMap<>();
                notifyParams.put("senderName", letter.getSenderName());
                notifyParams.put("title", letter.getTitle());
                notifyParams.put("targetEmail", XssUtil.escape(letter.getTargetEmail()));
                notifyParams.put("createTime", letter.getCreateTime().format(DATE_FORMATTER));
                mailService.sendMail(letter.getUserEmail(), "sender_notify", notifyParams);
            } catch (Exception e) {
                logger.warn("Sender notify failed after letter delivered: key={}, userEmail={}, error={}",
                        letter.getLetterKey(), letter.getUserEmail(), e.getMessage());
            }
        }
    }

    /**
     * 构建邮件中的图片HTML
     * 数据库中存储的已是OSS直链，直接使用
     */
    private String buildImageHtml(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            return "";
        }
        String[] urls = imageUrl.split(",");
        StringBuilder sb = new StringBuilder();
        for (String url : urls) {
            String trimmed = url.trim();
            if (!trimmed.isEmpty()) {
                sb.append("<img src=\"").append(XssUtil.escape(trimmed))
                        .append("\" alt=\"信件图片\" style=\"max-width:100%;margin-top:15px;display:block;border:0;\"/>");
            }
        }
        return sb.toString();
    }
}
