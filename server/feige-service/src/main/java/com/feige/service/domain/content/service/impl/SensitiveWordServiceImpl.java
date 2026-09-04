package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.mapper.SensitiveWordMapper;
import com.feige.service.domain.content.service.SensitiveWordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * P1-9: 敏感词服务实现
 */
@Slf4j
@Service
public class SensitiveWordServiceImpl extends ServiceImpl<SensitiveWordMapper, SensitiveWord> implements SensitiveWordService {

    @Override
    public List<String> getEnabledWords() {
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SensitiveWord::getState, 0)
               .select(SensitiveWord::getWord);
        List<SensitiveWord> words = list(wrapper);
        return words.stream()
                .map(SensitiveWord::getWord)
                .filter(StringUtils::hasText)
                .collect(Collectors.toList());
    }

    @Override
    public Page<SensitiveWord> pageWords(int page, int pageSize, String category, Integer state, String keyword) {
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(category)) {
            wrapper.eq(SensitiveWord::getCategory, category);
        }
        if (state != null) {
            wrapper.eq(SensitiveWord::getState, state);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(SensitiveWord::getWord, keyword);
        }
        wrapper.orderByDesc(SensitiveWord::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public void addWord(SensitiveWord word) {
        if (!StringUtils.hasText(word.getWord())) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "敏感词不能为空");
        }
        if (word.getState() == null) {
            word.setState(0);
        }
        if (!StringUtils.hasText(word.getCategory())) {
            word.setCategory("other");
        }
        word.setCreateTime(LocalDateTime.now());
        word.setUpdateTime(LocalDateTime.now());
        save(word);
    }

    @Override
    public void updateWord(String id, SensitiveWord word) {
        word.setId(id);
        word.setUpdateTime(LocalDateTime.now());
        updateById(word);
    }

    @Override
    public void deleteWord(String id) {
        removeById(id);
    }

    @Override
    public int batchImport(List<String> words, String category) {
        if (words == null || words.isEmpty()) {
            return 0;
        }
        String cat = StringUtils.hasText(category) ? category : "other";
        int count = 0;
        for (String word : words) {
            if (!StringUtils.hasText(word.trim())) continue;
            SensitiveWord sw = new SensitiveWord();
            sw.setWord(word.trim());
            sw.setCategory(cat);
            sw.setState(0);
            sw.setCreateTime(LocalDateTime.now());
            sw.setUpdateTime(LocalDateTime.now());
            try {
                save(sw);
                count++;
            } catch (Exception e) {
                // 重复词跳过
            }
        }
        return count;
    }
}
