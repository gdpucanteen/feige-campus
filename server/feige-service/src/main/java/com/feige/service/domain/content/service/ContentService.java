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
     * P0-3 跨校广场: 浏览目标学校的公开帖子（visibleRange=0 且 contentState 正常）。
     * 登录用户可浏览任意学校的公开内容；schoolId<=0（无法确定目标学校）返回空页。
     * 即使目标学校是本人学校，也只返回完全公开的帖子（跨校模式不放行"仅自己可见"内容）。
     */
    Page<Content> getCrossContents(int page, int pageSize, int schoolId,
                                   String plateId, int contentType, String userId);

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
     * BUG-8: 受信任的内部删除 — 跳过作者校验。
     * 仅供已在上层完成版主/管理员鉴权的路径调用（如版主删除端点 moderate-delete），
     * 解决"先校验版主身份、deleteContent 又要求调用者是帖主"导致的版主删除必然 403。
     * @param contentId 帖子ID
     * @param operatorId 操作人（版主/管理员）用户ID，仅用于日志审计
     */
    void deleteContentByModerator(String contentId, String operatorId);

    /**
     * BUG-3/BUG-4: 按帖子ID批量回查 DB，以 DB 为权威数据源做可见范围与状态过滤。
     * ES 索引不含 visibleRange 字段（反序列化恒为 0），搜索结果必须回查 DB 过滤，
     * 剔除"仅自己可见"帖（非查看者本人）、非正常状态帖与已删除帖。
     * @param candidates 候选帖子列表（如 ES 返回结果）
     * @param viewerUserId 查看者用户ID（JWT 身份），null 表示匿名（仅公开帖可见）
     * @return 可见的帖子列表（DB 权威版本，保持入参顺序）
     */
    java.util.List<Content> filterVisible(java.util.List<Content> candidates, String viewerUserId);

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
     * 管理端分页查询：支持按帖子状态过滤（state=null 时不过滤，含待审核/已下架）
     */
    Page<Content> pageContents(int page, int size, Integer plateId, Integer schoolId,
                                String keyword, String sort, Integer state);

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
