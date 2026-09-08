package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.mapper.SignUpActivityMapper;
import com.feige.service.domain.social.mapper.SignUpInfoMapper;
import com.feige.service.domain.social.service.SignUpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class SignUpServiceImpl extends ServiceImpl<SignUpActivityMapper, SignUpActivity> implements SignUpService {

    private final SignUpInfoMapper signUpInfoMapper;
    // V2复审修复: 付费活动报名校验 — 查询该用户对该活动的已支付记录
    // (限界修复: 经 payment 域 PayRecordService 门面查询，不再直接依赖 PayRecordMapper)
    private final com.feige.service.domain.payment.service.PayRecordService payRecordService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SignUpActivity createActivity(SignUpActivity activity) {
        // 修复 Mass Assignment: 强制服务端赋值敏感字段，覆盖客户端传入值
        activity.setId(IdUtils.generateOrderedId());
        activity.setState(0);
        activity.setCurrentCount(0);
        activity.setCreateTime(LocalDateTime.now());
        activity.setUpdateTime(LocalDateTime.now());
        save(activity);
        log.info("报名活动创建: id={}, ownerId={}", activity.getId(), activity.getOwnerId());
        return activity;
    }

    @Override
    public Page<SignUpActivity> getActivityList(String ownerId, int kind, int state, int schoolId, int alumniOnly, int pageNum, int pageSize) {
        LambdaQueryWrapper<SignUpActivity> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(ownerId)) {
            wrapper.eq(SignUpActivity::getOwnerId, ownerId);
        }
        if (kind >= 0) wrapper.eq(SignUpActivity::getKind, kind);
        if (state >= 0) wrapper.eq(SignUpActivity::getState, state);
        if (schoolId > 0) wrapper.eq(SignUpActivity::getSchoolId, schoolId);
        if (alumniOnly >= 0) wrapper.eq(SignUpActivity::getAlumniOnly, alumniOnly);
        wrapper.orderByDesc(SignUpActivity::getCreateTime);
        return page(new Page<>(pageNum, pageSize), wrapper);
    }

    @Override
    public SignUpActivity getActivityDetail(String activityId) {
        SignUpActivity activity = getById(activityId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "活动不存在");
        }
        return activity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SignUpInfo signUp(String activityId, String userId, String name, String phone, String remark) {
        SignUpActivity activity = getActivityDetail(activityId);
        if (activity.getState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该活动当前不可报名");
        }

        // 检查报名截止时间
        if (activity.getDeadline() != null && activity.getDeadline().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "报名已截止");
        }

        // 检查是否已报名
        if (hasSignedUp(activityId, userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已报名该活动");
        }

        // V2复审修复: 付费活动报名校验 — deposit>0 的活动必须存在该用户对该活动的
        // 已支付(PAID, payState=1)支付记录（PayRecord orderType=SIGNUP、relatedId=活动id），
        // 与小程序"先支付后报名"流程配套，防止绕过支付伪造报名。
        // 注意放在 atomicIncrementCount 之前: 未支付直接拒绝，不占用名额
        if (activity.getDeposit() != null && activity.getDeposit().signum() > 0) {
            if (!payRecordService.hasPaidRecord(userId, "SIGNUP", activityId)) {
                log.info("付费活动报名被拒绝(无已支付记录): activityId={}, userId={}, deposit={}",
                        activityId, userId, activity.getDeposit());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该活动为付费活动，请先完成支付后再报名");
            }
        }

        // S7修复: 原子检查名额并自增计数，防竞态超限
        int affected = signUpInfoMapper.atomicIncrementCount(activityId);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "名额已满");
        }

        // SVC-009修复: 移除 catch 块中的手动 atomicDecrementCount
        // 整个方法有 @Transactional，insert 失败时事务会自动回滚 atomicIncrementCount
        // 手动 decrement 会导致双重回退（手动 + 事务），使报名计数被多减
        SignUpInfo info = new SignUpInfo();
        info.setId(IdUtils.generateOrderedId());
        info.setActivityId(activityId);
        info.setUserId(userId);
        info.setName(name);
        info.setPhone(phone);
        info.setRemark(remark);
        info.setState(0); // 已报名
        info.setCreateTime(LocalDateTime.now());
        info.setUpdateTime(LocalDateTime.now());
        try {
            signUpInfoMapper.insert(info);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // BUG-16修复: hasSignedUp为check-then-act，并发重复报名以唯一键兜底
            // (与LotteryServiceImpl.participate同模式)；事务回滚自动归还atomicIncrementCount占用的名额
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已报名该活动");
        }
        log.info("用户报名成功: activityId={}, userId={}", activityId, userId);
        return info;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelSignUp(String activityId, String userId) {
        SignUpInfo info = signUpInfoMapper.selectOne(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getUserId, userId)
                .in(SignUpInfo::getState, 0, 1));
        if (info == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未找到报名记录");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重取消
        int affected = signUpInfoMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SignUpInfo>()
                        .eq(SignUpInfo::getActivityId, activityId)
                        .eq(SignUpInfo::getUserId, userId)
                        .in(SignUpInfo::getState, 0, 1)
                        .set(SignUpInfo::getState, 2)
                        .set(SignUpInfo::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未找到报名记录");
        }
        // S7修复: 取消报名时原子自减计数
        signUpInfoMapper.atomicDecrementCount(activityId);
        log.info("用户取消报名: activityId={}, userId={}", activityId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void checkIn(String activityId, String userId) {
        // S13修复: 原子条件UPDATE，防竞态重复签到
        int affected = signUpInfoMapper.atomicCheckIn(activityId, userId);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未找到有效报名记录或已签到");
        }
        log.info("用户签到成功: activityId={}, userId={}", activityId, userId);
    }

    @Override
    public Page<SignUpInfo> getSignUpList(String activityId, int page, int pageSize) {
        return signUpInfoMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<SignUpInfo>()
                        .eq(SignUpInfo::getActivityId, activityId)
                        .orderByDesc(SignUpInfo::getCreateTime));
    }

    @Override
    public Page<SignUpActivity> getMyActivities(String userId, int page, int pageSize) {
        // S12修复: 使用真正分页查询，不再硬编码 LIMIT 1000
        // 先分页查用户报名记录
        Page<SignUpInfo> infoPage = signUpInfoMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<SignUpInfo>()
                        .eq(SignUpInfo::getUserId, userId)
                        .orderByDesc(SignUpInfo::getCreateTime));

        if (infoPage.getRecords().isEmpty()) {
            return new Page<>(page, pageSize, 0);
        }

        java.util.List<String> activityIds = infoPage.getRecords().stream()
                .map(SignUpInfo::getActivityId)
                .distinct()
                .collect(java.util.stream.Collectors.toList());

        // 按报名记录顺序查询对应活动
        java.util.List<SignUpActivity> activities = list(new LambdaQueryWrapper<SignUpActivity>()
                .in(SignUpActivity::getId, activityIds));

        // 保持与报名记录相同的顺序
        java.util.Map<String, SignUpActivity> activityMap = activities.stream()
                .collect(java.util.stream.Collectors.toMap(SignUpActivity::getId, a -> a, (a, b) -> a));
        java.util.List<SignUpActivity> ordered = activityIds.stream()
                .map(activityMap::get)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toList());

        Page<SignUpActivity> result = new Page<>(page, pageSize, infoPage.getTotal());
        result.setRecords(ordered);
        return result;
    }

    @Override
    public boolean hasSignedUp(String activityId, String userId) {
        return signUpInfoMapper.selectCount(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getUserId, userId)
                .in(SignUpInfo::getState, 0, 1)) > 0;
    }
}
