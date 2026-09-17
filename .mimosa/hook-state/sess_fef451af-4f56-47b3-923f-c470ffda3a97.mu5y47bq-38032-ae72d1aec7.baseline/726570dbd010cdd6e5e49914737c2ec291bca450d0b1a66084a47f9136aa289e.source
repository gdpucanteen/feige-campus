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

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class SignUpServiceImpl extends ServiceImpl<SignUpActivityMapper, SignUpActivity> implements SignUpService {

    /** P0-7: 核销码随机源 — SecureRandom 防可预测（6位数字码，含前导0） */
    private static final SecureRandom VERIFY_CODE_RANDOM = new SecureRandom();
    /** P0-7: 活动内撞码重试次数（1M 空间下实际几乎不会触发） */
    private static final int VERIFY_CODE_GEN_RETRIES = 5;
    /** DIMC-05: 自动关闭单批扫描上限（对齐 LotteryServiceImpl.AUTO_DRAW_BATCH_LIMIT 的有界批次口径） */
    static final int AUTO_CLOSE_BATCH_LIMIT = 100;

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
        // F-1修复(dim-consistency): 增加金额匹配 — 仅认可 amount == deposit 的 PAID 记录，
        // 防"历史低价单(如 0.01 元攻击单)绕过押金锁名额"（配合 createPayment SIGNUP 分支服务端取价）。
        // 注意放在 atomicIncrementCount 之前: 未支付直接拒绝，不占用名额
        if (activity.getDeposit() != null && activity.getDeposit().signum() > 0) {
            if (!payRecordService.hasPaidRecordWithAmount(userId, "SIGNUP", activityId, activity.getDeposit())) {
                log.info("付费活动报名被拒绝(无与押金等额的已支付记录): activityId={}, userId={}, deposit={}",
                        activityId, userId, activity.getDeposit());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "该活动为付费活动，请先完成支付后再报名（金额需与活动定价一致）");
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
        // P0-7: 报名成功即签发6位签到核销码（防用户自签，组织者凭码核销）
        info.setVerifyCode(generateActivityUniqueCode(activityId));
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
    public void checkIn(String activityId, String userId, String verifyCode) {
        // P0-7改造: 先取本人有效报名记录，判断该活动是否要求凭码核销
        SignUpInfo info = signUpInfoMapper.selectOne(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getUserId, userId)
                .eq(SignUpInfo::getState, 0));
        if (info == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未找到有效报名记录或已签到");
        }
        // V5-R1-2修复(P1) 防自签彻底化: 报名记录已签发核销码的活动直接禁用 /check-in 自签分支
        // （含原"本人持本人码"比对路径 — 核销码对本人完全可见(/my-signup 回传)，比对自己的码
        // 等于没防，用户报名后可立即凭码提前自签）。权威核销仅组织者 /verify 一条路；
        // 存量无码记录（verifyCode 为 NULL 且未触发懒生成）保持原直接签到行为不受影响。
        if (StringUtils.hasText(info.getVerifyCode())) {
            log.info("已签发核销码的活动拒绝 /check-in 自签(须组织者核销): activityId={}, userId={}", activityId, userId);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "本活动需组织者核验签到，请向组织者出示您的签到码");
        }
        // S13修复: 原子条件UPDATE，防竞态重复签到（回写 checked_in_time）
        int affected = signUpInfoMapper.atomicCheckIn(activityId, userId);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未找到有效报名记录或已签到");
        }
        // V5-R1-2: 能走到这里的只剩存量无码记录的自助签到（有码记录已在上方被拒绝）
        log.info("用户自助签到成功(存量无码记录): activityId={}, userId={}", activityId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SignUpInfo getMySignUp(String activityId, String userId) {
        SignUpInfo info = signUpInfoMapper.selectOne(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getUserId, userId)
                .in(SignUpInfo::getState, 0, 1));
        if (info == null) {
            return null;
        }
        // P0-7存量兜底: 老报名记录无核销码时懒生成并回写（此后该记录需凭码核销）
        if (!StringUtils.hasText(info.getVerifyCode())) {
            String code = generateActivityUniqueCode(activityId);
            if (signUpInfoMapper.backfillVerifyCode(info.getId(), code) > 0) {
                info.setVerifyCode(code);
            } else {
                // 并发下他人已写入 — 重读最新值，避免返回脏 null
                info = signUpInfoMapper.selectById(info.getId());
            }
        }
        return info;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SignUpInfo verifyByCode(String activityId, String code) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "核销码不能为空");
        }
        String normalized = code.trim();
        if (!normalized.matches("\\d{6}")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "核销码格式错误，应为6位数字");
        }
        // 同活动内理论上码已去重，仍按创建序取最早一条，防御极端撞码
        java.util.List<SignUpInfo> matched = signUpInfoMapper.selectList(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getVerifyCode, normalized)
                .in(SignUpInfo::getState, 0, 1)
                .orderByAsc(SignUpInfo::getCreateTime));
        if (matched.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "核销码无效，请确认用户出示的签到码");
        }
        SignUpInfo target = matched.stream().filter(i -> i.getState() == 0).findFirst().orElse(null);
        if (target == null) {
            throw new BusinessException(ErrorCode.CONFLICT, "该核销码已核销，请勿重复核销");
        }
        // CAS 核销: 仅 state=0 可置为 state=1 并回写核销时间，防并发重复核销
        int affected = signUpInfoMapper.atomicVerifyById(target.getId());
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "该核销码已核销，请勿重复核销");
        }
        target.setState(1);
        target.setCheckedInTime(LocalDateTime.now());
        log.info("组织者核销成功: activityId={}, userId={}", activityId, target.getUserId());
        return target;
    }

    @Override
    public long countCheckedIn(String activityId) {
        return signUpInfoMapper.selectCount(new LambdaQueryWrapper<SignUpInfo>()
                .eq(SignUpInfo::getActivityId, activityId)
                .eq(SignUpInfo::getState, 1));
    }

    /**
     * P0-7: 生成活动内不重复的6位数字核销码（SecureRandom）
     * 全局唯一性无必要（按 activityId+userId 隔离），仅做活动内去重重试；
     * 极端并发下仍可能撞码（影响仅为按码核销命中先后），可接受
     */
    private String generateActivityUniqueCode(String activityId) {
        String candidate = null;
        for (int i = 0; i < VERIFY_CODE_GEN_RETRIES; i++) {
            candidate = String.format("%06d", VERIFY_CODE_RANDOM.nextInt(1_000_000));
            if (signUpInfoMapper.selectCount(new LambdaQueryWrapper<SignUpInfo>()
                    .eq(SignUpInfo::getActivityId, activityId)
                    .eq(SignUpInfo::getVerifyCode, candidate)) == 0) {
                return candidate;
            }
        }
        log.warn("核销码活动内去重重试耗尽，使用最后一次候选: activityId={}", activityId);
        return candidate;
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

    /**
     * DIMC-05 修复(dim-consistency E-2): 报名活动终态兜底 — 此前 state 仅创建时置 0，
     * 全系统无任何关闭/结束写点（"开始即永生"）。定时任务每 5 分钟扫描
     * "报名截止时间(deadline)已过且仍在报名中(state=0)"的活动，CAS 批量置已结束(state=1)。
     *
     * 语义边界:
     *  - deadline 为 NULL 的活动无触发时间，不参与自动关闭（保持既有语义，仅可手动关闭）；
     *  - CAS 批量 UPDATE（WHERE state=0 AND deadline<=now AND id IN(...)）收窄扫描与执行间
     *    的竞态窗口：扫描后已被并发关闭/取消(state≠0)或 deadline 被顺延的行 affected 不计入，
     *    多实例/多轮扫描天然幂等；
     *  - 单批 LIMIT 100 有界，存量积压分轮消化。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int autoCloseExpiredActivities() {
        List<SignUpActivity> dueList = list(new LambdaQueryWrapper<SignUpActivity>()
                .eq(SignUpActivity::getState, 0)
                .isNotNull(SignUpActivity::getDeadline)
                .le(SignUpActivity::getDeadline, LocalDateTime.now())
                .orderByAsc(SignUpActivity::getDeadline)
                .last("LIMIT " + AUTO_CLOSE_BATCH_LIMIT));
        if (dueList.isEmpty()) {
            return 0;
        }
        // CAS 批量置终态: 仅 state=0 且 deadline 仍已过期的行会被关闭
        int closed = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SignUpActivity>()
                .eq(SignUpActivity::getState, 0)
                .le(SignUpActivity::getDeadline, LocalDateTime.now())
                .in(SignUpActivity::getId, dueList.stream().map(SignUpActivity::getId).toList())
                .set(SignUpActivity::getState, 1)
                .set(SignUpActivity::getUpdateTime, LocalDateTime.now()));
        if (closed > 0) {
            log.info("报名活动批量自动关闭: due={}, closed={}", dueList.size(), closed);
        }
        return closed;
    }

    /**
     * DIMC-05: 组织者/管理员手动关闭活动（鉴权在 Controller 层，与 verify/participants 同口径）。
     * CAS: 仅报名中(state=0)可关闭；并发重复关闭/已取消(state=2)/已结束(1) affected=0 → CONFLICT。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void closeActivity(String activityId, String operatorUserId) {
        if (!StringUtils.hasText(activityId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "活动ID不能为空");
        }
        SignUpActivity activity = getById(activityId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "活动不存在");
        }
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SignUpActivity>()
                .eq(SignUpActivity::getId, activityId)
                .eq(SignUpActivity::getState, 0)
                .set(SignUpActivity::getState, 1)
                .set(SignUpActivity::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "活动已结束或已取消，请勿重复关闭");
        }
        log.info("报名活动手动关闭: activityId={}, operatorId={}", activityId, operatorUserId);
    }

    /**
     * DIMC-03 (dim-consistency B-5): 组织者注销时批量关闭其报名中(state=0)的活动。
     *
     * 语义边界:
     *  - CAS 批量 UPDATE（WHERE owner_id=? AND state=0）与 autoCloseExpiredActivities 同款收窄竞态：
     *    并发已关闭/已取消(state≠0)的行 affected 不计入，多轮调用天然幂等；
     *  - 已报名记录保持（不影响他人），核销码随活动关闭自然失效（组织者线下知悉，DIMC-03 豁免项）；
     *  - 付费活动已付押金的报名者退款走既有用户取消报名/押金通道，不在注销清理范围内重复处理。
     *
     * 事务语义: 不加 @Transactional — 调用方（deleteAccount）有事务则天然加入；
     * 整体 try-catch，绝不向调用方抛出阻断注销主流程。
     */
    @Override
    public int closeOpenActivitiesForDeletion(String ownerId) {
        if (!StringUtils.hasText(ownerId)) {
            return 0;
        }
        try {
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SignUpActivity>()
                            .eq(SignUpActivity::getOwnerId, ownerId)
                            .eq(SignUpActivity::getState, 0)
                            .set(SignUpActivity::getState, 1)
                            .set(SignUpActivity::getUpdateTime, LocalDateTime.now()));
            if (affected > 0) {
                log.info("注销清理-组织者报名活动批量关闭: ownerId={}, closed={}", ownerId, affected);
            }
            return affected;
        } catch (Exception e) {
            log.error("注销清理-组织者报名活动关闭失败(留人工兜底): ownerId={}, err={}", ownerId, e.getMessage(), e);
            return 0;
        }
    }
}
