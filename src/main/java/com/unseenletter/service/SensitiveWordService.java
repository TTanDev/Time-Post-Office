package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.unseenletter.entity.SensitiveWord;
import com.unseenletter.mapper.SensitiveWordMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

@Service
public class SensitiveWordService {

    private final SensitiveWordMapper mapper;
    private Set<String> activeWords = new CopyOnWriteArraySet<>();

    public SensitiveWordService(SensitiveWordMapper mapper) {
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        refreshCache();
    }

    public void refreshCache() {
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SensitiveWord::getIsActive, 1);
        List<SensitiveWord> words = mapper.selectList(wrapper);
        activeWords.clear();
        for (SensitiveWord w : words) {
            activeWords.add(w.getWord().toLowerCase());
        }
    }

    /**
     * 检查文本是否包含敏感词，返回匹配到的敏感词，无则返回 null
     */
    public String match(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase();
        for (String word : activeWords) {
            if (lower.contains(word)) {
                return word;
            }
        }
        return null;
    }

    public Page<SensitiveWord> list(int page, int size, String category) {
        Page<SensitiveWord> pageParam = new Page<>(page, size);
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        if (category != null && !category.isEmpty()) {
            wrapper.eq(SensitiveWord::getCategory, category);
        }
        wrapper.orderByDesc(SensitiveWord::getCreateTime);
        return mapper.selectPage(pageParam, wrapper);
    }

    public void add(SensitiveWord word) {
        word.setIsActive(1);
        mapper.insert(word);
        refreshCache();
    }

    public void update(SensitiveWord word) {
        mapper.updateById(word);
        refreshCache();
    }

    public void delete(Long id) {
        mapper.deleteById(id);
        refreshCache();
    }

    public void toggleActive(Long id, int active) {
        SensitiveWord word = mapper.selectById(id);
        if (word != null) {
            word.setIsActive(active);
            mapper.updateById(word);
            refreshCache();
        }
    }
}
