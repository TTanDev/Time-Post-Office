package com.unseenletter.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class LetterCacheService {

    private static final Logger logger = LoggerFactory.getLogger(LetterCacheService.class);

    private Cache<String, Map<String, Object>> queryCache;

    @PostConstruct
    public void init() {
        this.queryCache = Caffeine.newBuilder()
                .maximumSize(5000)
                .expireAfterWrite(30, TimeUnit.SECONDS)
                .build();
        logger.info("LetterCacheService initialized: queryCache expireAfterWrite=30s");
    }

    public Map<String, Object> getFromQueryCache(String key) {
        return queryCache.getIfPresent(key);
    }

    public void putToQueryCache(String key, Map<String, Object> value) {
        queryCache.put(key, value);
    }

    public void invalidateQueryCache(String letterKey) {
        if (letterKey != null) {
            queryCache.invalidate(letterKey);
        }
    }
}
