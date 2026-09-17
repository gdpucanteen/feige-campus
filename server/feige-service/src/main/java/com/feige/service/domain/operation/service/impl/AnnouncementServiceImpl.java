package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.mapper.AnnouncementMapper;
import com.feige.service.domain.operation.service.AnnouncementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 公告服务实现 — ARCH-008: 独立公告表，不再复用 SignUpActivity
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementServiceImpl extends ServiceImpl<AnnouncementMapper, Announcement> implements AnnouncementService {

    @Override
    public Page<Announcement> pageAnnouncements(int page, int pageSize, Integer type, Integer state, Integer schoolId) {
        // R07-BUG-8修复: 分页参数夹紧，防止超大 pageSize 放大查询（管理端入口同样防护）
        page = Math.max(page, 1);
        pageSize = clampPageSize(pageSize);
        LambdaQueryWrapper<Announcement> wrapper = new LambdaQueryWrapper<>();
        if (type != null) {
            wrapper.eq(Announcement::getType, type);
        }
        if (state != null) {
            wrapper.eq(Announcement::getState, state);
        }
        if (schoolId != null && schoolId > 0) {
            wrapper.and(w -> w.eq(Announcement::getSchoolId, schoolId).or().eq(Announcement::getSchoolId, 0));
        }
        wrapper.orderByDesc(Announcement::getSortWeight)
               .orderByDesc(Announcement::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public Page<Announcement> pagePublished(int page, int pageSize, Integer schoolId, Integer type) {
        // R07-BUG-8修复: 公开接口（GET /v1/announcement/list 为 permitAll）分页参数夹紧
        page = Math.max(page, 1);
        pageSize = clampPageSize(pageSize);
        LambdaQueryWrapper<Announcement> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Announcement::getState, 1); // 已发布
        // schoolId > 0 时按学校过滤，同时包含全局公告(schoolId=0)
        if (schoolId != null && schoolId > 0) {
            wrapper.and(w -> w.eq(Announcement::getSchoolId, schoolId)
                              .or().eq(Announcement::getSchoolId, 0));
        }
        if (type != null) {
            wrapper.eq(Announcement::getType, type);
        }
        wrapper.orderByDesc(Announcement::getSortWeight)
               .orderByDesc(Announcement::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Announcement createAnnouncement(Announcement announcement, String createBy) {
        // BUG-234: title和content的XSS消毒
        if (announcement.getTitle() != null) {
            announcement.setTitle(org.jsoup.Jsoup.clean(announcement.getTitle(), org.jsoup.safety.Safelist.basic()));
        }
        if (announcement.getContent() != null) {
            announcement.setContent(org.jsoup.Jsoup.clean(announcement.getContent(), org.jsoup.safety.Safelist.relaxed()));
        }
        if (announcement.getTitle() == null || announcement.getTitle().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "公告标题不能为空");
        }
        announcement.setId(null);
        announcement.setState(0); // 默认草稿
        // V2复审修复(V2-D2-05): 租户归属校验 — 非平台级操作者(JWT 含学校信息)强制 schoolId=自己的学校，
        // 忽略调用方传入的 schoolId，防止学校管理员伪造全局公告(schoolId=0)草稿或越权创建他校公告。
        // 平台级操作者(JWT 无学校信息)保持调用方取值（允许创建全局公告）。
        // 注: 操作者身份来自服务端 JWT 请求属性（非客户端可控输入），与 update/publish 的
        // assertSchoolAccess 口径一致，补齐"建"这一漏网路径。
        Long operatorSchoolId = com.feige.common.security.SecurityUtils.getCurrentSchoolId();
        if (operatorSchoolId != null && operatorSchoolId > 0) {
            announcement.setSchoolId(operatorSchoolId.intValue());
        }
        if (announcement.getSortWeight() == null) {
            announcement.setSortWeight(0);
        }
        announcement.setCreateBy(createBy);
        announcement.setCreateTime(LocalDateTime.now());
        announcement.setUpdateTime(LocalDateTime.now());
        save(announcement);
        log.info("公告创建: id={}, title={}, createBy={}", announcement.getId(), announcement.getTitle(), createBy);
        return announcement;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateAnnouncement(String id, Announcement announcement, Integer schoolId) {
        Announcement existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        assertSchoolAccess(existing, schoolId);
        // BUG-235: 使用 LambdaUpdateWrapper 只更新允许的字段，防止 Mass Assignment
        // BUG-234: 对 title 和 content 做XSS消毒
        LambdaUpdateWrapper<Announcement> wrapper = new LambdaUpdateWrapper<Announcement>()
                .eq(Announcement::getId, id)
                .set(Announcement::getUpdateTime, LocalDateTime.now());
        if (announcement.getTitle() != null) {
            String cleanTitle = org.jsoup.Jsoup.clean(announcement.getTitle(), org.jsoup.safety.Safelist.basic());
            wrapper.set(Announcement::getTitle, cleanTitle);
        }
        if (announcement.getContent() != null) {
            String cleanContent = org.jsoup.Jsoup.clean(announcement.getContent(), org.jsoup.safety.Safelist.relaxed());
            wrapper.set(Announcement::getContent, cleanContent);
        }
        if (announcement.getType() != null) {
            wrapper.set(Announcement::getType, announcement.getType());
        }
        // R07-BUG-7修复: 仅平台级管理员（操作者 schoolId 为空/0）可变更公告归属。
        // 学校管理员传入的 schoolId 一律忽略，防止把全局公告(schoolId=0)改挂到自己学校。
        // 注: 操作者身份来自 Controller 传入的 JWT schoolId（服务端属性，非客户端可控输入）。
        if (announcement.getSchoolId() != null && isPlatformLevel(schoolId)) {
            wrapper.set(Announcement::getSchoolId, announcement.getSchoolId());
        }
        if (announcement.getSortWeight() != null) {
            wrapper.set(Announcement::getSortWeight, announcement.getSortWeight());
        }
        // V2复审修复(V2-D2-04): V32 迁移已幂等添加 bbs_announcement.imageUrl 列
        //（实体 @TableField("imageUrl") 为真实映射，此前"DDL 无该列/非表字段"的删除理由不成立），
        // 恢复配图更新分支 — 否则公告配图创建后永不可改（静默丢字段）。
        // 语义与 title/content/type 一致: 传 null 表示不修改
        if (announcement.getImageUrl() != null) {
            wrapper.set(Announcement::getImageUrl, announcement.getImageUrl());
        }
        // 不允许通过更新改变 state、createBy、createTime，需调用 publish/unpublish
        update(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(String id, Integer schoolId) {
        Announcement existing = getById(id);
        if (existing == null) throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        assertSchoolAccess(existing, schoolId);
        boolean affected = update(new LambdaUpdateWrapper<Announcement>()
                .eq(Announcement::getId, id)
                .in(Announcement::getState, 0, 2) // 草稿或已下架公告可重新发布
                .set(Announcement::getState, 1)
                .set(Announcement::getUpdateTime, LocalDateTime.now()));
        if (!affected) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "发布公告失败，公告可能已发布");
        }
        log.info("公告发布: id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unpublish(String id, Integer schoolId) {
        Announcement existing = getById(id);
        if (existing == null) throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        assertSchoolAccess(existing, schoolId);
        boolean affected = update(new LambdaUpdateWrapper<Announcement>()
                .eq(Announcement::getId, id)
                .eq(Announcement::getState, 1) // CAS: 仅已发布可下架
                .set(Announcement::getState, 2)
                .set(Announcement::getUpdateTime, LocalDateTime.now()));
        if (!affected) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "下架失败，可能不是已发布状态");
        }
        log.info("公告下架: id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteAnnouncement(String id, String userId, boolean isAdmin, Integer schoolId) {
        Announcement existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        assertSchoolAccess(existing, schoolId);
        // BUG-236: 删除权限校验 — 只有创建者或管理员可以删除
        if (!isAdmin && (existing.getCreateBy() == null || !existing.getCreateBy().equals(userId))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除此公告");
        }
        removeById(id); // 逻辑删除
        log.info("公告删除: id={}, createBy={}, deleteBy={}", id, existing.getCreateBy(), userId);
    }

    /**
     * R07-BUG-7修复: 学校资源访问校验。
     * <ul>
     *   <li>全局公告(schoolId=0)：仅平台级管理员（操作者 schoolId 为空/0）可更新/发布/下架/删除；
     *       学校管理员直接拒绝，防止跨租户篡改全局公告内容或将其改挂到自己学校。</li>
     *   <li>学校级公告：仅本校管理员（或平台级管理员）可操作。</li>
     * </ul>
     */
    private void assertSchoolAccess(Announcement announcement, Integer schoolId) {
        if (isGlobal(announcement.getSchoolId()) && !isPlatformLevel(schoolId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作全局公告，仅平台管理员可操作");
        }
        if (schoolId != null && schoolId > 0
                && announcement.getSchoolId() != null && announcement.getSchoolId() > 0
                && !schoolId.equals(announcement.getSchoolId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他学校公告");
        }
    }

    /** 全局公告: school_id = 0 */
    private static boolean isGlobal(Integer schoolId) {
        return schoolId != null && schoolId == 0;
    }

    /** 平台级管理员: 操作者 schoolId 为空或 0（超管 JWT 无学校信息） */
    private static boolean isPlatformLevel(Integer schoolId) {
        return schoolId == null || schoolId <= 0;
    }

    /** R07-BUG-8修复: pageSize 统一上限，防止单次请求拉取全量行 */
    private static int clampPageSize(int pageSize) {
        if (pageSize > 100) return 100;
        return Math.max(pageSize, 1);
    }
}
