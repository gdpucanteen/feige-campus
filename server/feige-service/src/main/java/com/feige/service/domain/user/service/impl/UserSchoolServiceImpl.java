package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.mapper.UserSchoolMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.UserSchoolService;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
public class UserSchoolServiceImpl extends ServiceImpl<UserSchoolMapper, UserSchool> implements UserSchoolService {

    private final PiiEncryptionService piiEncryptionService;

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
        record.setId(IdUtils.generateOrderedId());
        record.setUserId(userId);
        record.setSchoolId(schoolId);
        record.setStuNum(stuNum);
        // T2.5: realName 和 idCardUrl 加密后存储，不落明文
        record.setRealName(piiEncryptionService.encrypt(realName));
        record.setIdCardUrl(piiEncryptionService.encrypt(idCardUrl));
        record.setState(0); // 待审核
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        save(record);
        log.info("校友认证申请提交: userId={}, schoolId={}", userId, schoolId);
        return record;
    }

    @Override
    public UserSchool getMyVerification(String userId) {
        UserSchool record = getOne(new LambdaQueryWrapper<UserSchool>()
                .eq(UserSchool::getUserId, userId)
                .orderByDesc(UserSchool::getCreateTime)
                .last("LIMIT 1"), false);
        // T2.5: 解密 realName 供用户本人查看
        if (record != null && record.getRealName() != null) {
            record.setRealName(piiEncryptionService.decrypt(record.getRealName()));
        }
        return record;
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
        Page<UserSchool> result = page(new Page<>(safePage(page), safePageSize(pageSize)), wrapper);
        // T2.5: 管理列表脱敏 — realName 解密后脱敏，idCardUrl 隐藏
        for (UserSchool record : result.getRecords()) {
            if (record.getRealName() != null) {
                String decrypted = piiEncryptionService.decrypt(record.getRealName());
                record.setRealName(piiEncryptionService.maskName(decrypted));
            }
            record.setIdCardUrl(null);
        }
        return result;
    }

    /**
     * V2复审修复(V2-2): 管理端认证审核专用分页查询。
     * pageVerifications 为用户侧脱敏口径（姓名掩码 + idCardUrl 置 null），管理员审核时
     * 既看不到真实姓名也看不到证件照，无法核对。本方法保留同一过滤/排序条件，
     * 但将 realName/idCardUrl 解密为明文后返回，供 @PreAuthorize("hasRole('ADMIN')")
     * 的 AdminCertificationController 专用 — 用户侧接口仍走 pageVerifications 脱敏不变。
     */
    @Override
    public Page<UserSchool> pageVerificationsForAdmin(int page, int pageSize, Integer schoolId, Integer state) {
        LambdaQueryWrapper<UserSchool> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(UserSchool::getSchoolId, schoolId);
        }
        if (state != null && state >= 0) {
            wrapper.eq(UserSchool::getState, state);
        }
        wrapper.orderByDesc(UserSchool::getCreateTime);
        Page<UserSchool> result = page(new Page<>(safePage(page), safePageSize(pageSize)), wrapper);
        for (UserSchool record : result.getRecords()) {
            decryptPiiFieldsForAdmin(record);
        }
        return result;
    }

    /**
     * V2复审修复(V2-2): 管理端认证审核详情 — getById 直取实体返回的是 AES-GCM 密文
     * （realName/idCardUrl 写入时经 piiEncryptionService.encrypt），管理端渲染为乱码且构成密文泄露面。
     * 本方法解密后返回，仅限 ADMIN 角色路径使用。
     */
    @Override
    public UserSchool getVerificationDetailForAdmin(String id) {
        UserSchool record = getById(id);
        if (record != null) {
            decryptPiiFieldsForAdmin(record);
        }
        return record;
    }

    /** V2复审修复(V2-2): 管理端审核口径 — realName/idCardUrl 解密为明文（密钥未配置的开发环境原样返回） */
    private void decryptPiiFieldsForAdmin(UserSchool record) {
        if (record.getRealName() != null) {
            record.setRealName(piiEncryptionService.decrypt(record.getRealName()));
        }
        if (record.getIdCardUrl() != null) {
            record.setIdCardUrl(piiEncryptionService.decrypt(record.getIdCardUrl()));
        }
    }

    private static long safePage(int page) {
        return Math.max(1L, page);
    }

    private static long safePageSize(int pageSize) {
        return Math.min(100L, Math.max(1L, pageSize));
    }

    @Override
    public boolean isVerified(String userId) {
        return count(new LambdaQueryWrapper<UserSchool>()
                .eq(UserSchool::getUserId, userId)
                .eq(UserSchool::getState, 1)) > 0;
    }
}
