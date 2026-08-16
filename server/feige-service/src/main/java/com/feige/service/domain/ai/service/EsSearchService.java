package com.feige.service.domain.ai.service;

import com.feige.service.domain.content.entity.Content;

import java.util.List;

/**
 * Elasticsearch搜索Service接口
 */
public interface EsSearchService {

    /**
     * 索引帖子到ES
     */
    void indexContent(Content content);

    /**
     * 批量索引帖子
     */
    void batchIndex(List<Content> contents);

    /**
     * 从ES删除帖子索引
     */
    void deleteContent(String contentId);

    /**
     * ES全文搜索
     */
    List<Content> search(String keyword, int schoolId, int from, int size, Integer searchDuration);

    /**
     * 自动补全建议
     */
    List<String> suggest(String prefix, Integer schoolId);

    /**
     * 检查ES是否可用
     */
    boolean isAvailable();

    // ==================== P2: 二手商品搜索 ====================

    /**
     * P2: 索引二手商品到ES
     */
    void indexSecondhand(com.feige.service.domain.trade.entity.Secondhand item);

    /**
     * P2: 从ES删除二手商品索引
     */
    void deleteSecondhand(String itemId);

    /**
     * P2: 搜索二手商品
     */
    List<com.feige.service.domain.trade.entity.Secondhand> searchSecondhand(String keyword, int schoolId, int from, int size);
}
