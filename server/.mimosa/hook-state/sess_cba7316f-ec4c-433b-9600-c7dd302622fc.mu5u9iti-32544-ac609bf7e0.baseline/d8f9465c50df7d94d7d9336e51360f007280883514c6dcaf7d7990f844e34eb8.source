package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.content.entity.Content;

import java.util.List;
import java.util.Map;

/**
 * 搜索Service接口
 * 统一封装ES优先/MySQL降级的搜索逻辑
 */
public interface SearchService {

    /**
     * 帖子搜索(ES优先/MySQL降级)
     */
    Map<String, Object> searchContent(String keyword, int schoolId, int pageNum, int pageSize,
                                       Integer searchDuration, String userId);

    /**
     * 用户发帖搜索
     */
    Page<Content> searchUserContent(String searchUserId, int schoolId, int pageNum, int pageSize);

    /**
     * 时光机搜索
     */
    Page<Content> searchHistory(int schoolId, int pageNum, int pageSize, int duration, String userId);

    /**
     * 搜索建议(自动补全)
     */
    List<String> suggest(String prefix, Integer schoolId);

    /**
     * 热门搜索词
     */
    List<String> hotKeywords(Integer schoolId);

    /**
     * 全局搜索(帖子+板块)
     */
    Map<String, Object> globalSearch(String keyword, Integer schoolId, int limit);

    /**
     * 首页热门帖子
     */
    List<Content> getHotContents(Integer schoolId, int limit);

    /**
     * 用户搜索(按昵称模糊，脱敏返回公开字段)
     */
    List<java.util.Map<String, Object>> searchUser(String keyword);
}
