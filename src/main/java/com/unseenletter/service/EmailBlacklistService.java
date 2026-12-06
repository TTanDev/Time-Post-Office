package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.EmailBlacklist;
import com.unseenletter.mapper.EmailBlacklistMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class EmailBlacklistService {

    private final EmailBlacklistMapper mapper;
    private List<EmailBlacklist> activePatterns = new CopyOnWriteArrayList<>();

    public EmailBlacklistService(EmailBlacklistMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        refreshCache();
    }

    public void refreshCache() {
        LambdaQueryWrapper<EmailBlacklist> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(EmailBlacklist::getIsActive, 1);
        activePatterns = new CopyOnWriteArrayList<>(mapper.selectList(wrapper));
    }

    /**
     * 检查邮箱是否在黑名单中，匹配则返回匹配的模式，不匹配返回 null
     */
    public String match(String email) {
        if (email == null || email.isEmpty()) return null;
        String lower = email.toLowerCase();
        for (EmailBlacklist entry : activePatterns) {
            String pattern = entry.getEmailPattern().toLowerCase();
            if (matchesPattern(lower, pattern)) {
                return entry.getEmailPattern();
            }
        }
        return null;
    }

    private boolean matchesPattern(String email, String pattern) {
        if (pattern.startsWith("*")) {
            String suffix = pattern.substring(1);
            return email.endsWith(suffix);
        } else if (pattern.endsWith("*")) {
            String prefix = pattern.substring(0, pattern.length() - 1);
            return email.startsWith(prefix);
        } else {
            return email.equals(pattern);
        }
    }

    public Page<EmailBlacklist> list(int page, int size) {
        Page<EmailBlacklist> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<EmailBlacklist> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByDesc(EmailBlacklist::getCreateTime);
        return mapper.selectPage(pageParam, wrapper);
    }

    public void add(EmailBlacklist entry) {
        entry.setIsActive(1);
        mapper.insert(entry);
        refreshCache();
    }

    public void update(EmailBlacklist entry) {
        mapper.updateById(entry);
        refreshCache();
    }

    public void delete(Long id) {
        mapper.deleteById(id);
        refreshCache();
    }

    public void toggleActive(Long id, int active) {
        EmailBlacklist entry = mapper.selectById(id);
        if (entry != null) {
            entry.setIsActive(active);
            mapper.updateById(entry);
            refreshCache();
        }
    }
}
