package com.feige.service.domain.content.service;

import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.HotPostLibrary;

import java.util.List;

/**
 * 热帖推荐服务接口
 * 重构: 将 ContentController 中的热帖推荐逻辑下沉到 Service 层
 */
public interface HotPostService {

    /**
     * 获取热帖推荐(去重)
     * @param schoolId 学校ID
     * @param userId 用户ID
     * @return 推荐的帖子内容，无可用时返回null
     */
    Content getHotPost(int schoolId, String userId);

    /**
     * 添加热帖到热帖库
     * @param contentId 帖子ID
     * @param schoolId 学校ID
     * @param weight 权重
     */
    void addHotPost(String contentId, int schoolId, int weight);

    /**
     * 获取热帖库列表(管理端)
     */
    List<HotPostLibrary> getHotPostLibrary(int schoolId);

    /**
     * 获取热帖库列表(管理端，含帖子标题/作者等展示信息)
     */
    List<java.util.Map<String, Object>> getHotPostLibraryDetail(int schoolId);

    /**
     * 上/下架热帖（isActive 软删除）
     */
    void setHotPostActive(String id, boolean active);
}
