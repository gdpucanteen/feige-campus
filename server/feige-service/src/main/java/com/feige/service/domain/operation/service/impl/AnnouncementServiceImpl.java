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
        if (announcement.getSchoolId() != null) {
            wrapper.set(Announcement::getSchoolId, announcement.getSchoolId());
        }
        if (announcement.getSortWeight() != null) {
            wrapper.set(Announcement::getSortWeight, announcement.getSortWeight());
        }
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

    private void assertSchoolAccess(Announcement announcement, Integer schoolId) {
        if (schoolId != null && schoolId > 0
                && announcement.getSchoolId() != null && announcement.getSchoolId() > 0
                && !schoolId.equals(announcement.getSchoolId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他学校公告");
        }
    }
}
