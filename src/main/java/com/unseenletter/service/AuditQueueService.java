package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import com.unseenletter.util.XssUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;

@Service
public class AuditQueueService {

    private static final Logger logger = LoggerFactory.getLogger(AuditQueueService.class);

    private final LetterMapper letterMapper;
    private final AuditService auditService;
    private final ImageAuditService imageAuditService;
    private final LetterCacheService letterCacheService;
    private final SystemConfigService systemConfigService;

    @Value("${app.audit-queue-capacity:2000}")
    private int auditQueueCapacity;
    private BlockingQueue<Long> auditQueue;
    private final Deque<Long> apiCallTimestamps = new ArrayDeque<>();
    private ExecutorService executorService;
    private volatile boolean running = true;

    public AuditQueueService(LetterMapper letterMapper, AuditService auditService,
                             ImageAuditService imageAuditService, LetterCacheService letterCacheService,
                             SystemConfigService systemConfigService) {
        this.letterMapper = letterMapper;
        this.auditService = auditService;
        this.imageAuditService = imageAuditService;
        this.letterCacheService = letterCacheService;
        this.systemConfigService = systemConfigService;
    }

    @PostConstruct
    public void init() {
        auditQueue = new LinkedBlockingQueue<>(Math.max(100, auditQueueCapacity));
        // 单线程线程池，同一时间只审核一个任务，最低优先级
        executorService = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "audit-worker");
            t.setPriority(Thread.MIN_PRIORITY); // 最低优先级
            t.setDaemon(true); // 守护线程，不阻止JVM关闭
            return t;
        });

        // 启动时恢复待审核的信件到队列
        recoverPendingLetters();

        // 启动审核工作线程
        executorService.submit(this::processAuditQueue);

        logger.info("AuditQueueService initialized with single-thread executor, priority=MIN");
    }

    /**
     * 启动时恢复待审核的信件到队列
     */
    private void recoverPendingLetters() {
        try {
            LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(Letter::getStatus, Letter.STATUS_PENDING);
            wrapper.orderByAsc(Letter::getCreateTime);
            // 只查询 ID，避免启动时把整封信（尤其是正文）全部加载到堆中。
            wrapper.select(Letter::getId);
            wrapper.last("LIMIT " + Math.max(100, auditQueueCapacity));
            List<Letter> pendingLetters = letterMapper.selectList(wrapper);
            int recovered = 0;
            for (Letter letter : pendingLetters) {
                if (auditQueue.offer(letter.getId())) {
                    recovered++;
                } else {
                    logger.warn("Audit queue capacity reached ({}), remaining pending letters will be retried later", auditQueueCapacity);
                    break;
                }
            }
            logger.info("Recovered {} pending letters to audit queue (capacity={})", recovered, auditQueueCapacity);
        } catch (Exception e) {
            logger.error("Failed to recover pending letters: {}", e.getMessage(), e);
        }
    }

    @PreDestroy
    public void destroy() {
        running = false;
        executorService.shutdownNow();
        logger.info("AuditQueueService shutdown");
    }

    /**
     * 等待获取API调用许可，动态读取系统配置中的 audit_qps_limit
     */
    private void acquireApiSlot() throws InterruptedException {
        int qpsLimit = systemConfigService.getAuditQpsLimit();
        long now = System.currentTimeMillis();
        long windowStart = now - 1000;

        // 清理窗口外的旧时间戳
        while (!apiCallTimestamps.isEmpty() && apiCallTimestamps.peekFirst() < windowStart) {
            apiCallTimestamps.pollFirst();
        }

        // 窗口已满，需要等待
        if (apiCallTimestamps.size() >= qpsLimit) {
            Long oldest = apiCallTimestamps.peekFirst();
            if (oldest != null) {
                long waitMs = oldest + 1000 - now + 10; // +10ms余量
                if (waitMs > 0) {
                    logger.debug("Audit QPS limit ({}) reached, waiting {}ms", qpsLimit, waitMs);
                    Thread.sleep(waitMs);
                }
            }
            long newNow = System.currentTimeMillis();
            while (!apiCallTimestamps.isEmpty() && apiCallTimestamps.peekFirst() < newNow - 1000) {
                apiCallTimestamps.pollFirst();
            }
        }

        apiCallTimestamps.addLast(System.currentTimeMillis());
    }

    /**
     * 定时补偿扫描：捞回因队列满或异常滞留超过 2 分钟的待审核信件
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void compensatePendingLetters() {
        if (!running || auditQueue == null) return;
        try {
            LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(Letter::getStatus, Letter.STATUS_PENDING)
                    .lt(Letter::getCreateTime, LocalDateTime.now().minusMinutes(2))
                    .orderByAsc(Letter::getCreateTime)
                    .select(Letter::getId)
                    .last("LIMIT 100");
            List<Letter> stuck = letterMapper.selectList(wrapper);
            int requeued = 0;
            for (Letter l : stuck) {
                if (!auditQueue.contains(l.getId()) && auditQueue.offer(l.getId())) {
                    requeued++;
                }
            }
            if (requeued > 0) {
                logger.info("Compensated {} stuck pending letters back into audit queue", requeued);
            }
        } catch (Exception e) {
            logger.warn("Pending letter compensation scan failed: {}", e.getMessage());
        }
    }

    /**
     * 将信件ID加入审核队列
     */
    public void enqueueAudit(Long letterId) {
        if (letterId == null) {
            logger.warn("Cannot enqueue null letterId");
            return;
        }

        boolean offered = auditQueue != null && auditQueue.offer(letterId);
        if (offered) {
            logger.info("Letter enqueued for audit: letterId={}, queueSize={}", letterId, auditQueue.size());
        } else {
            logger.warn("Audit queue full, letter audit delayed: letterId={}", letterId);
        }
    }

    public int getQueueSize() {
        return auditQueue == null ? 0 : auditQueue.size();
    }

    public boolean isRunning() {
        return running && executorService != null && !executorService.isShutdown();
    }

    /**
     * 审核队列处理线程
     */
    private void processAuditQueue() {
        logger.info("Audit worker thread started");

        while (running) {
            try {
                // 阻塞等待，有任务时才处理
                Long letterId = auditQueue.take();

                logger.info("Starting audit for letterId={}, queueRemaining={}", letterId, auditQueue.size());
                performAudit(letterId);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.info("Audit worker thread interrupted, shutting down");
                break;
            } catch (Exception e) {
                logger.error("Audit worker unexpected error: {}", e.getMessage(), e);
            }
        }

        logger.info("Audit worker thread stopped");
    }

    /**
     * 执行审核（文本+图片）
     * 审核异常时标记为被标记状态，等待人工处理
     */
    private void performAudit(Long letterId) {
        Letter letter = letterMapper.selectById(letterId);
        if (letter == null) {
            logger.warn("Letter not found for audit: letterId={}", letterId);
            return;
        }

        // 检查信件状态，只审核待审核状态的信件
        if (letter.getStatus() != Letter.STATUS_PENDING) {
            logger.info("Letter already processed, skipping audit: letterId={}, status={}", letterId, letter.getStatus());
            return;
        }

        try {
            // 1. 文本审核（还原 HTML 转义并覆盖发件人署名、标题、正文）- 不通过直接拦截，不需要二审
            String textToAudit = buildAuditText(letter);
            acquireApiSlot();
            AuditService.AuditResult textResult = auditService.auditText(textToAudit);
            if (AuditService.BLOCK.equals(textResult.suggestion()) || AuditService.REVIEW.equals(textResult.suggestion())) {
                letter.setStatus(Letter.STATUS_BLOCKED);
                letter.setAuditReason(textResult.reason());
                letter.setAuditTime(java.time.LocalDateTime.now());
                letterMapper.updateById(letter);
                letterCacheService.invalidateQueryCache(letter.getLetterKey());
                logger.info("Letter blocked by text audit: letterId={}, suggestion={}, reason={}", letterId, textResult.suggestion(), textResult.reason());
                return;
            }

            // 2. 图片审核（如果有图片，逐张申请 QPS 令牌）- 不通过或需人工复核进入被标记，需要二审
            if (letter.getImageUrl() != null && !letter.getImageUrl().isEmpty()) {
                ImageAuditService.AuditResult imageResult = auditImagesWithRateLimit(letter.getImageUrl());
                if (!ImageAuditService.AuditResult.PASS.equals(imageResult.suggestion())) {
                    letter.setStatus(Letter.STATUS_FLAGGED);
                    letter.setIsFlagged(1);
                    letter.setAuditReason(imageResult.reason());
                    letter.setAuditTime(java.time.LocalDateTime.now());
                    letterMapper.updateById(letter);
                    letterCacheService.invalidateQueryCache(letter.getLetterKey());
                    logger.info("Letter flagged by image audit: letterId={}, suggestion={}, reason={}", letterId, imageResult.suggestion(), imageResult.reason());
                    return;
                }
            }

            // 文字和图片都通过
            letter.setStatus(Letter.STATUS_APPROVED);
            letter.setAuditTime(java.time.LocalDateTime.now());
            letterMapper.updateById(letter);
            letterCacheService.invalidateQueryCache(letter.getLetterKey());
            logger.info("Letter approved: letterId={}", letterId);

        } catch (Exception e) {
            // 审核失败，标记为被标记状态等待人工处理
            logger.error("Audit failed for letterId={}, flagging for manual review: {}", letterId, e.getMessage());
            try {
                letter = letterMapper.selectById(letterId);
                if (letter != null && letter.getStatus() == Letter.STATUS_PENDING) {
                    letter.setStatus(Letter.STATUS_FLAGGED);
                    letter.setIsFlagged(1);
                    String reason = "审核服务异常，需人工处理";
                    letter.setAuditReason(reason);
                    letter.setAuditTime(java.time.LocalDateTime.now());
                    letterMapper.updateById(letter);
                    letterCacheService.invalidateQueryCache(letter.getLetterKey());
                }
            } catch (Exception ex) {
                logger.error("Failed to flag letter {}: {}", letterId, ex.getMessage());
            }
        }
    }

    private String buildAuditText(Letter letter) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, XssUtil.unescape(letter.getSenderName()));
        appendField(sb, XssUtil.unescape(letter.getTitle()));
        appendField(sb, XssUtil.unescape(letter.getContent()));
        return sb.toString();
    }

    private void appendField(StringBuilder sb, String field) {
        if (field != null && !field.isBlank()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(field);
        }
    }

    private ImageAuditService.AuditResult auditImagesWithRateLimit(String imageUrl) throws InterruptedException {
        String[] urls = imageUrl.split(",");
        ImageAuditService.AuditResult reviewResult = null;
        for (String singleUrl : urls) {
            String trimmed = singleUrl.trim();
            if (trimmed.isEmpty()) continue;
            acquireApiSlot();
            ImageAuditService.AuditResult result = imageAuditService.auditSingleImage(trimmed);
            if (ImageAuditService.AuditResult.BLOCK.equals(result.suggestion())) {
                return result;
            }
            if (ImageAuditService.AuditResult.REVIEW.equals(result.suggestion()) && reviewResult == null) {
                reviewResult = result;
            }
        }
        return reviewResult != null
                ? reviewResult
                : new ImageAuditService.AuditResult(true, ImageAuditService.AuditResult.PASS, null);
    }
}
