package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.unseenletter.entity.Letter;
import com.unseenletter.mapper.LetterMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;

@Service
public class OrphanImageCleanupService {

    private static final Logger logger = LoggerFactory.getLogger(OrphanImageCleanupService.class);
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".heic", ".heif");

    private final LetterMapper letterMapper;
    private final OssService ossService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${aliyun.oss.inventory.enabled:false}")
    private boolean enabled;

    @Value("${aliyun.oss.inventory.destination-bucket:}")
    private String inventoryDestinationBucket;

    @Value("${aliyun.oss.inventory.prefix:}")
    private String inventoryPrefix;

    @Value("${aliyun.oss.inventory.id:}")
    private String inventoryId;

    @Value("${aliyun.oss.inventory.retention-hours:72}")
    private long retentionHours;

    @Value("${aliyun.oss.inventory.max-delete:200}")
    private int maxDelete;

    public OrphanImageCleanupService(LetterMapper letterMapper, OssService ossService) {
        this.letterMapper = letterMapper;
        this.ossService = ossService;
    }

    @Scheduled(cron = "${aliyun.oss.inventory.cron:0 30 3 * * ?}")
    public void cleanupByInventory() {
        if (!enabled) {
            return;
        }
        if (inventoryId == null || inventoryId.isBlank()) {
            logger.warn("OSS inventory cleanup skipped: aliyun.oss.inventory.id is empty");
            return;
        }

        String destinationBucket = inventoryDestinationBucket == null || inventoryDestinationBucket.isBlank()
                ? ossService.getBucketName()
                : inventoryDestinationBucket.trim();

        try {
            Set<String> referencedKeys = loadReferencedImageKeys();
            String manifestKey = findLatestManifestKey(destinationBucket);
            if (manifestKey == null) {
                logger.warn("OSS inventory cleanup skipped: no manifest.json found");
                return;
            }

            CleanupStats stats = cleanupManifest(destinationBucket, manifestKey, referencedKeys);
            logger.info("OSS orphan cleanup done: manifest={}, scanned={}, deleted={}, skippedReferenced={}, skippedYoung={}, skippedNonImage={}",
                    manifestKey, stats.scanned, stats.deleted, stats.skippedReferenced, stats.skippedYoung, stats.skippedNonImage);
        } catch (Exception e) {
            logger.error("OSS orphan cleanup failed: {}", e.getMessage(), e);
        }
    }

    private Set<String> loadReferencedImageKeys() {
        LambdaQueryWrapper<Letter> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Letter::getImageUrl).isNotNull(Letter::getImageUrl);
        List<Letter> letters = letterMapper.selectList(wrapper);

        Set<String> keys = new HashSet<>();
        for (Letter letter : letters) {
            String imageUrl = letter.getImageUrl();
            if (imageUrl == null || imageUrl.isBlank()) {
                continue;
            }
            for (String url : imageUrl.split(",")) {
                String key = extractOssKey(url.trim());
                if (key != null) {
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    private String findLatestManifestKey(String destinationBucket) {
        String prefix = buildInventoryRootPrefix();
        List<String> keys = ossService.listObjectKeys(destinationBucket, prefix);
        return keys.stream()
                .filter(key -> key.endsWith("/manifest.json"))
                .max(String::compareTo)
                .orElse(null);
    }

    private CleanupStats cleanupManifest(String destinationBucket, String manifestKey, Set<String> referencedKeys) throws Exception {
        String manifest = ossService.readObjectText(destinationBucket, manifestKey);
        JsonNode root = objectMapper.readTree(manifest);
        String fileSchema = root.path("fileSchema").asText("");
        int keyIndex = schemaIndex(fileSchema, "Key");
        int lastModifiedIndex = schemaIndex(fileSchema, "LastModifiedDate");
        if (keyIndex < 0 || lastModifiedIndex < 0) {
            throw new IllegalStateException("Inventory schema must contain Key and LastModifiedDate: " + fileSchema);
        }

        CleanupStats stats = new CleanupStats();
        Instant cutoff = Instant.now().minus(Duration.ofHours(retentionHours));
        JsonNode files = root.path("files");
        if (!files.isArray()) {
            return stats;
        }

        for (JsonNode file : files) {
            String dataKey = file.path("key").asText("");
            if (dataKey.isBlank()) {
                continue;
            }
            cleanupDataFile(destinationBucket, dataKey, keyIndex, lastModifiedIndex, referencedKeys, cutoff, stats);
            if (stats.deleted >= maxDelete) {
                logger.warn("OSS orphan cleanup reached max-delete limit: {}", maxDelete);
                break;
            }
        }
        return stats;
    }

    private void cleanupDataFile(String destinationBucket, String dataKey, int keyIndex, int lastModifiedIndex,
                                 Set<String> referencedKeys, Instant cutoff, CleanupStats stats) throws Exception {
        try (InputStream inputStream = ossService.openObjectStream(destinationBucket, dataKey);
             GZIPInputStream gzipInputStream = dataKey.endsWith(".gz") ? new GZIPInputStream(inputStream) : null;
             BufferedReader reader = new BufferedReader(new InputStreamReader(
                     gzipInputStream != null ? gzipInputStream : inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                stats.scanned++;
                List<String> columns = parseCsvLine(line);
                if (columns.size() <= Math.max(keyIndex, lastModifiedIndex)) {
                    continue;
                }

                String objectKey = decodeOssKey(columns.get(keyIndex));
                if (!isManagedImageKey(objectKey)) {
                    stats.skippedNonImage++;
                    continue;
                }
                if (referencedKeys.contains(objectKey)) {
                    stats.skippedReferenced++;
                    continue;
                }

                Instant lastModified = parseOssInstant(columns.get(lastModifiedIndex));
                if (lastModified == null || lastModified.isAfter(cutoff)) {
                    stats.skippedYoung++;
                    continue;
                }

                ossService.deleteObject(objectKey);
                stats.deleted++;
                logger.info("Deleted orphan OSS image: key={}, lastModified={}", objectKey, lastModified);
                if (stats.deleted >= maxDelete) {
                    return;
                }
            }
        }
    }

    private String buildInventoryRootPrefix() {
        StringBuilder prefix = new StringBuilder();
        if (inventoryPrefix != null && !inventoryPrefix.isBlank()) {
            prefix.append(trimSlashes(inventoryPrefix)).append("/");
        }
        prefix.append(ossService.getBucketName()).append("/")
                .append(trimSlashes(inventoryId)).append("/");
        return prefix.toString();
    }

    private boolean isManagedImageKey(String key) {
        if (key == null || !key.startsWith(ossService.getDir())) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (String ext : IMAGE_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private String extractOssKey(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String clean = url.trim();
        int q = clean.indexOf('?');
        if (q >= 0) {
            clean = clean.substring(0, q);
        }
        int hash = clean.indexOf('#');
        if (hash >= 0) {
            clean = clean.substring(0, hash);
        }
        String uploadPrefix = withSlash(ossService.getUploadEndpoint());
        String hostPrefix = withSlash(ossService.getHost());
        String rawKey = null;
        if (clean.startsWith(uploadPrefix)) {
            rawKey = clean.substring(uploadPrefix.length());
        } else if (clean.startsWith(hostPrefix)) {
            rawKey = clean.substring(hostPrefix.length());
        } else if (clean.startsWith(ossService.getDir())) {
            rawKey = clean;
        }
        return rawKey == null ? null : decodeOssKey(rawKey);
    }

    private int schemaIndex(String schema, String name) {
        if (schema == null || schema.isBlank()) {
            return -1;
        }
        String[] columns = schema.split(",");
        for (int i = 0; i < columns.length; i++) {
            if (name.equals(columns[i].trim())) {
                return i;
            }
        }
        return -1;
    }

    private List<String> parseCsvLine(String line) {
        List<String> columns = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                columns.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        columns.add(current.toString());
        return columns;
    }

    private String decodeOssKey(String key) {
        if (key == null || key.isEmpty()) {
            return key;
        }
        try {
            // 保留文件名中的字面 '+'，避免 URLDecoder 将 '+' 误转为空格导致活跃图片被误判为孤儿对象
            return URLDecoder.decode(key.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return key;
        }
    }

    private Instant parseOssInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            // OSS inventory examples can use HH-mm-ss instead of HH:mm:ss.
        }
        int t = value.indexOf('T');
        int z = value.endsWith("Z") ? value.length() - 1 : value.length();
        if (t > 0 && z - t == 9) {
            String normalized = value.substring(0, t + 3) + ":"
                    + value.substring(t + 4, t + 6) + ":"
                    + value.substring(t + 7);
            try {
                return Instant.parse(normalized);
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
        return null;
    }

    private String withSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value : value + "/";
    }

    private String trimSlashes(String value) {
        String result = value == null ? "" : value.trim();
        while (result.startsWith("/")) {
            result = result.substring(1);
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static class CleanupStats {
        private int scanned;
        private int deleted;
        private int skippedReferenced;
        private int skippedYoung;
        private int skippedNonImage;
    }
}
