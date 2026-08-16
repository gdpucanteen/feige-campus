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
    public Page<Announcement> pageAnnouncements(int page, int pageSize, Integer type, Integer state) {
        LambdaQueryWrapper<Announcement> wrapper = new LambdaQueryWrapper<>();
        if (type != null) {
            wrapper.eq(Announcement::getType, type);
        }
        if (state != null) {
            wrapper.eq(Announcement::getState, state);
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
    public void updateAnnouncement(String id, Announcement announcement) {
        Announcement existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        announcement.setId(id);
        announcement.setUpdateTime(LocalDateTime.now());
        // 不允许通过更新改变 state，需调用 publish/unpublish
        announcement.setState(existing.getState());
        updateById(announcement);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(String id) {
        boolean affected = update(new LambdaUpdateWrapper<Announcement>()
                .eq(Announcement::getId, id)
                .eq(Announcement::getState, 0) // CAS: 仅草稿可发布
                .set(Announcement::getState, 1)
                .set(Announcement::getUpdateTime, LocalDateTime.now()));
        if (!affected) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "发布公告失败，可能不是草稿状态");
        }
        log.info("公告发布: id={}", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unpublish(String id) {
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
    public void deleteAnnouncement(String id) {
        if (getById(id) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        removeById(id); // 逻辑删除
        log.info("公告删除: id={}", id);
    }
}
