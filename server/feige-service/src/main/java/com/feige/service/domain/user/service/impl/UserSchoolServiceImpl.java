package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.mapper.UserSchoolMapper;
import com.feige.service.domain.user.service.UserSchoolService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 校友认证服务实现
 */
@Slf4j
@Service
public class UserSchoolServiceImpl extends ServiceImpl<UserSchoolMapper, UserSchool> implements UserSchoolService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserSchool submitVerification(String userId, Integer schoolId, String stuNum,
                                          String realName, String idCardUrl) {
        if (!StringUtils.hasText(userId) || schoolId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID和学校不能为空");
        }

        // 检查是否已有认证记录
        UserSchool existing = getOne(new LambdaQueryWrapper<UserSchool>()
                .eq(UserSchool::getUserId, userId)
                .eq(UserSchool::getSchoolId, schoolId)
                .orderByDesc(UserSchool::getCreateTime)
                .last("LIMIT 1"), false);

        if (existing != null && existing.getState() != null && existing.getState() == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已有待审核的认证申请");
        }
        if (existing != null && existing.getState() != null && existing.getState() == 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已通过认证，无需重复申请");
        }

        UserSchool record = new UserSchool();
        record.setId(IdUtils.generateId());
        record.setUserId(userId);
        record.setSchoolId(schoolId);
        record.setStuNum(stuNum);
        record.setRealName(realName);
        record.setIdCardUrl(idCardUrl);
        record.setState(0); // 待审核
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        save(record);
        log.info("校友认证申请提交: userId={}, schoolId={}", userId, schoolId);
        return record;
    }

    @Override
    public UserSchool getMyVerification(String userId) {
        return getOne(new LambdaQueryWrapper<UserSchool>()
                .eq(UserSchool::getUserId, userId)
                .orderByDesc(UserSchool::getCreateTime)
                .last("LIMIT 1"), false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reviewVerification(String id, boolean approved, String rejectReason) {
        UserSchool record = getById(id);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "认证记录不存在");
        }
        if (record.getState() == null || record.getState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该申请已审核");
        }

        // 修复: 使用CAS原子UPDATE防止并发双重审核
        int newState = approved ? 1 : 2;
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserSchool> updateWrapper =
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserSchool>()
                        .eq(UserSchool::getId, id)
                        .eq(UserSchool::getState, 0)
                        .set(UserSchool::getState, newState)
                        .set(UserSchool::getUpdateTime, LocalDateTime.now());
        if (!approved) {
            updateWrapper.set(UserSchool::getRejectReason, rejectReason);
        }
        int affected = baseMapper.update(null, updateWrapper);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该申请已审核");
        }
        log.info("校友认证审核: id={}, approved={}", id, approved);
    }

    @Override
    public Page<UserSchool> pageVerifications(int page, int pageSize, Integer schoolId, Integer state) {
        LambdaQueryWrapper<UserSchool> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(UserSchool::getSchoolId, schoolId);
        }
        if (state != null && state >= 0) {
            wrapper.eq(UserSchool::getState, state);
        }
        wrapper.orderByDesc(UserSchool::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public boolean isVerified(String userId) {
        return count(new LambdaQueryWrapper<UserSchool>()
                .eq(UserSchool::getUserId, userId)
                .eq(UserSchool::getState, 1)) > 0;
    }
}
