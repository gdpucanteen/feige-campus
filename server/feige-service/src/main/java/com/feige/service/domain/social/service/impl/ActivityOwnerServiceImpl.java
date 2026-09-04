package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.ActivityOwner;
import com.feige.service.domain.social.mapper.ActivityOwnerMapper;
import com.feige.service.domain.social.service.ActivityOwnerService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Slf4j
@Service
public class ActivityOwnerServiceImpl extends ServiceImpl<ActivityOwnerMapper, ActivityOwner> implements ActivityOwnerService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ActivityOwner applyOwner(String userId, String ownerName, int ownerType,
                                     String contactInfo, Integer schoolId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(ownerName)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID和主办方名称不能为空");
        }

        // 检查是否已申请
        ActivityOwner existing = getOne(new LambdaQueryWrapper<ActivityOwner>()
                .eq(ActivityOwner::getUserId, userId)
                .orderByDesc(ActivityOwner::getCreateTime)
                .last("LIMIT 1"), false);

        if (existing != null && existing.getState() != null && existing.getState() == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已有待审核的申请");
        }
        if (existing != null && existing.getState() != null && existing.getState() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已是认证主办方");
        }

        ActivityOwner owner = new ActivityOwner();
        owner.setId(IdUtils.generateOrderedId());
        owner.setUserId(userId);
        owner.setOwnerName(ownerName);
        owner.setOwnerType(ownerType);
        owner.setContactInfo(contactInfo);
        owner.setSchoolId(schoolId);
        owner.setState(0); // 待审核
        owner.setCreateTime(LocalDateTime.now());
        owner.setUpdateTime(LocalDateTime.now());
        save(owner);
        log.info("主办方申请提交: userId={}, ownerName={}", userId, ownerName);
        return owner;
    }

    @Override
    public ActivityOwner getMyOwnerInfo(String userId) {
        return getOne(new LambdaQueryWrapper<ActivityOwner>()
                .eq(ActivityOwner::getUserId, userId)
                .orderByDesc(ActivityOwner::getCreateTime)
                .last("LIMIT 1"), false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reviewOwner(String id, boolean approved, String rejectReason) {
        ActivityOwner owner = getById(id);
        if (owner == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "主办方记录不存在");
        }
        if (owner.getState() == null || owner.getState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该申请已审核");
        }

        // 修复: 使用CAS原子UPDATE防止并发双重审核
        int newState = approved ? 1 : 2;
        // Bug修复: IService.update(Wrapper)返回boolean而非int，改用baseMapper.update获取影响行数
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ActivityOwner>()
                .eq(ActivityOwner::getId, id)
                .eq(ActivityOwner::getState, 0)
                .set(ActivityOwner::getState, newState)
                .set(ActivityOwner::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该申请已审核");
        }
        log.info("主办方审核: id={}, approved={}", id, approved);
    }

    @Override
    public Page<ActivityOwner> pageOwners(int page, int pageSize, Integer schoolId, Integer state) {
        LambdaQueryWrapper<ActivityOwner> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(ActivityOwner::getSchoolId, schoolId);
        }
        if (state != null && state >= 0) {
            wrapper.eq(ActivityOwner::getState, state);
        }
        wrapper.orderByDesc(ActivityOwner::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }
}
