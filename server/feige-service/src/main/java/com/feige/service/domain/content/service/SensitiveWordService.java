package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.SensitiveWord;

import java.util.List;

/**
 * P1-9: 敏感词服务接口
 */
public interface SensitiveWordService extends IService<SensitiveWord> {

    /**
     * 获取启用的敏感词列表
     */
    List<String> getEnabledWords();

    /**
     * 分页查询敏感词
     */
    Page<SensitiveWord> pageWords(int page, int pageSize, String category, Integer state, String keyword);

    /**
     * 新增敏感词
     */
    void addWord(SensitiveWord word);

    /**
     * 更新敏感词
     */
    void updateWord(String id, SensitiveWord word);

    /**
     * 删除敏感词
     */
    void deleteWord(String id);

    /**
     * 批量导入敏感词
     */
    int batchImport(List<String> words, String category);
}
