package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.operation.entity.Announcement;

/**
 * 公告服务接口 — ARCH-008: 独立公告表
 */
public interface AnnouncementService extends IService<Announcement> {

    /**
     * 分页查询公告（管理员）
     */
    Page<Announcement> pageAnnouncements(int page, int pageSize, Integer type, Integer state, Integer schoolId);

    /**
     * 分页查询已发布公告（公开接口）
     */
    Page<Announcement> pagePublished(int page, int pageSize, Integer schoolId, Integer type);

    /**
     * 创建公告（草稿）
     */
    Announcement createAnnouncement(Announcement announcement, String createBy);

    /**
     * 更新公告
     */
    void updateAnnouncement(String id, Announcement announcement, Integer schoolId);

    /**
     * 发布公告（草稿→已发布）
     */
    void publish(String id, Integer schoolId);

    /**
     * 下架公告（已发布→已下架）
     */
    void unpublish(String id, Integer schoolId);

    /**
     * 删除公告（逻辑删除）
     * BUG-236: 增加权限校验，只有创建者或管理员可删除
     */
    void deleteAnnouncement(String id, String userId, boolean isAdmin, Integer schoolId);
}
