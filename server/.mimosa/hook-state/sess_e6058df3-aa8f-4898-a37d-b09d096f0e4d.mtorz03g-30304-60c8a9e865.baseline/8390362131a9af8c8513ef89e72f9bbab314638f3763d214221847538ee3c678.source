package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Content;

/**
 * 帖子服务接口 — 对齐原始 ContentService 的核心方法
 */
public interface ContentService extends IService<Content> {

    /**
     * 发布帖子
     */
    Content publishContent(Content content);

    /**
     * 获取首页帖子列表
     */
    Page<Content> getHomeContents(int page, int pageSize, int schoolId,
                                    String plateId, String requestType,
                                    int contentType, String userId);

    /**
     * 获取帖子详情
     */
    Content getContentById(String contentId);

    /**
     * BUG-P2-13: 获取帖子详情（含当前用户的点赞/收藏状态）
     * @param contentId 帖子ID
     * @param userId 当前用户ID（可为null，匿名用户不返回状态）
     */
    Content getContentById(String contentId, String userId);

    /**
     * 时光机/精选热帖
     */
    Page<Content> getHistoryContents(int page, int pageSize, int schoolId,
                                      String requestType, int contentType,
                                      int duration, String userId);

    /**
     * 搜索帖子
     */
    Page<Content> searchContents(int page, int pageSize, int schoolId,
                                 String keyword, int contentType, String userId);

    /**
     * 获取用户发布的帖子
     */
    Page<Content> getUserContents(int page, int pageSize, String userId, int schoolId);

    /**
     * 删除帖子（仅发布者）
     */
    void deleteContent(String contentId, String userId);

    /**
     * 更新帖子状态（管理员操作）
     */
    void updateContentState(String contentId, int state);

    /**
     * 点赞帖子（Redis防重复）
     */
    void likeContent(String contentId, String userId);

    /**
     * 兼容旧接口：分页查询帖子列表
     */
    Page<Content> pageContents(int page, int size, Integer plateId, Integer schoolId,
                                String keyword, String sort);

    /**
     * 兼容旧接口：获取帖子详情
     */
    Content getContentDetail(String id);

    /**
     * 兼容旧接口：点赞/取消点赞
     */
    boolean toggleLike(String contentId, String userId);

    /**
     * 兼容旧接口：收藏/取消收藏
     */
    boolean toggleCollect(String contentId, String userId);

    /**
     * B2修复: 检查用户是否已收藏指定帖子
     */
    boolean isCollected(String contentId, String userId);

    /**
     * BUG-P2-5: 按话题标签搜索帖子
     * @param page 页码
     * @param pageSize 每页条数
     * @param schoolId 学校ID
     * @param tag 话题标签
     * @return 帖子分页
     */
    Page<Content> searchByTopicTag(int page, int pageSize, int schoolId, String tag);

    /**
     * BUG-P2-5: 获取热门话题标签（基于帖子数量统计）
     * @param schoolId 学校ID
     * @param limit 返回条数
     * @return 热门话题标签列表
     */
    java.util.List<String> getHotTopicTags(int schoolId, int limit);

    /**
     * 兼容旧接口：折叠帖子
     */
    void foldContent(String contentId, String operatorId, String reason);

    /**
     * P1-6: 置顶/取消置顶帖子
     */
    void toggleTop(String contentId, boolean isTop);

    /**
     * P1-6: 加精/取消加精帖子
     */
    void toggleSpecial(String contentId, boolean isSpecial);

    /**
     * P1-6: 获取置顶帖子列表
     */
    java.util.List<Content> getTopContents(int schoolId, String plateId);

    /**
     * 获取用户收藏的帖子列表
     */
    Page<Content> getCollectList(String userId, int page, int pageSize);

    /**
     * 获取用户点赞的帖子列表
     */
    Page<Content> getLikeList(String userId, int page, int pageSize);

    /**
     * P3-20: 标记帖子为已解决/取消标记（悬赏帖用）
     * 仅帖子作者可操作
     */
    void toggleSolved(String contentId, String userId, boolean solved);

    /**
     * P3-19: 增加转发数（转发时调用）
     */
    void incrementForward(String contentId);

    /**
     * P3-20: 查询已解决帖子列表（知识库沉淀）
     */
    Page<Content> getSolvedContents(int page, int pageSize, int schoolId);

    /**
     * P3-21: 获取话题详情（含帖子数、简介等统计信息）
     */
    java.util.Map<String, Object> getTopicDetail(String tag, int schoolId);
}
