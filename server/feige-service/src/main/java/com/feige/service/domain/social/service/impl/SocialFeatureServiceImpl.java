package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.InviteCodeLottery;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.entity.SevenDayPerson;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.entity.SevenDaySquare;
import com.feige.service.domain.social.mapper.InviteCodeLotteryMapper;
import com.feige.service.domain.social.mapper.InviteCodeParticipantMapper;
import com.feige.service.domain.social.mapper.SevenDayCoupleMapper;
import com.feige.service.domain.social.mapper.SevenDayPersonMapper;
import com.feige.service.domain.social.mapper.SevenDaySquareMapper;
import com.feige.service.domain.social.service.SocialFeatureService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 社交功能服务实现
 * 迁移自旧系统云函数: sevenDayCoupleSQL + luckDrawSQL
 *
 * 核心改造:
 * 1. 云数据库 → MySQL (MyBatis-Plus)
 * 2. 云函数回调 → Spring Service 方法调用
 * 3. 随机匹配算法保留原逻辑
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialFeatureServiceImpl implements SocialFeatureService {

    /**
     * DMI_RANDOM_USED_ONLY_ONCE 修复: SecureRandom 实例复用，避免每次抽奖新建实例
     * (新实例可能使用相近种子且构造开销大); SecureRandom 线程安全
     */
    private static final java.security.SecureRandom SECURE_RANDOM = new java.security.SecureRandom();

    private final SevenDayPersonMapper sevenDayPersonMapper;
    private final SevenDayCoupleMapper sevenDayCoupleMapper;
    private final SevenDaySquareMapper sevenDaySquareMapper;
    private final InviteCodeLotteryMapper inviteCodeLotteryMapper;
    private final InviteCodeParticipantMapper inviteCodeParticipantMapper;

    // ====================== 七日情侣 ======================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> sevenDaySignup(String userId, Integer schoolId, String batchNum,
                                                String sex, String education) {
        if (!StringUtils.hasText(userId) || schoolId == null || schoolId < 1
                || !StringUtils.hasText(sex) || !StringUtils.hasText(education) || !StringUtils.hasText(batchNum)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "性别/学历/批次号不能为空");
        }
        if (!"男".equals(sex) && !"女".equals(sex)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "性别值无效");
        }

        // 幂等: 检查是否已报名
        SevenDayPerson existing = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, userId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));
        if (existing != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已报名本期七日情侣");
        }

        SevenDayPerson person = new SevenDayPerson();
        person.setId(IdUtils.generateOrderedId());
        person.setUserId(userId);
        person.setSchoolId(schoolId);
        person.setBatchNum(batchNum);
        person.setSex(sex);
        person.setEducation(education);
        person.setSquareState(1); // 默认进入心动广场
        person.setSquarePairState(0);
        person.setSquareLikeNum(0);
        person.setSquarePopupState(0);
        person.setCreateTime(LocalDateTime.now());
        person.setUpdateTime(LocalDateTime.now());
        sevenDayPersonMapper.insert(person);

        log.info("七日情侣报名成功: userId={}, schoolId={}, batch={}", userId, schoolId, batchNum);
        Map<String, Object> result = new HashMap<>();
        result.put("person", person);
        result.put("message", "报名成功");
        return result;
    }

    @Override
    public Map<String, Object> sevenDayGetUserInfo(String userId, Integer schoolId, String batchNum) {
        SevenDayPerson userRecord = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, userId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));

        // 查找配对对象
        SevenDayCouple couple = null;
        if (userRecord != null) {
            if ("男".equals(userRecord.getSex())) {
                couple = sevenDayCoupleMapper.selectOne(
                        new LambdaQueryWrapper<SevenDayCouple>()
                                .eq(SevenDayCouple::getBoyUserId, userId)
                                .eq(SevenDayCouple::getSchoolId, schoolId)
                                .eq(SevenDayCouple::getBatchNum, batchNum));
            } else if ("女".equals(userRecord.getSex())) {
                couple = sevenDayCoupleMapper.selectOne(
                        new LambdaQueryWrapper<SevenDayCouple>()
                                .eq(SevenDayCouple::getGirlUserId, userId)
                                .eq(SevenDayCouple::getSchoolId, schoolId)
                                .eq(SevenDayCouple::getBatchNum, batchNum));
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("userRecord", userRecord);
        result.put("coupleRecord", couple);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> sevenDayLikePerson(String userId, Integer schoolId, String batchNum,
                                                    String targetUserId, int likeState) {
        if (!StringUtils.hasText(userId) || schoolId == null || schoolId < 1
                || !StringUtils.hasText(batchNum) || !StringUtils.hasText(targetUserId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "批次号和目标用户不能为空");
        }
        if (userId.equals(targetUserId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能对自己表达心动");
        }
        if (likeState != 0 && likeState != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "心动状态无效");
        }
        // 获取用户记录
        SevenDayPerson userRecord = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, userId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));
        if (userRecord == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未报名七日情侣");
        }

        // 检查目标用户是否在广场
        if (Objects.equals(userRecord.getSquareState(), 0)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Requester has left the seven-day square");
        }

        SevenDayPerson target = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, targetUserId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));
        if (target == null || (target.getSquareState() != null && target.getSquareState() == 0)) {
            Map<String, Object> r = new HashMap<>();
            r.put("squareState", 0);
            r.put("message", "对方已退出心动广场");
            return r;
        }

        // 查找或创建心动记录
        SevenDaySquare squareRecord = sevenDaySquareMapper.selectOne(
                new LambdaQueryWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, userId)
                        .eq(SevenDaySquare::getSchoolId, schoolId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .eq(SevenDaySquare::getTargetUserId, targetUserId));

        if (likeState == 1) {
            // 心动
            if (squareRecord == null) {
                squareRecord = new SevenDaySquare();
                squareRecord.setId(IdUtils.generateOrderedId());
                squareRecord.setUserId(userId);
                squareRecord.setSchoolId(schoolId);
                squareRecord.setBatchNum(batchNum);
                squareRecord.setTargetUserId(targetUserId);
                squareRecord.setLikeState(1);
                squareRecord.setCreateTime(LocalDateTime.now());
                squareRecord.setUpdateTime(LocalDateTime.now());
                sevenDaySquareMapper.insert(squareRecord);

                // 心动次数+1(原子操作) — 仅新增记录时才递增
                sevenDayPersonMapper.update(null,
                        new LambdaUpdateWrapper<SevenDayPerson>()
                                .eq(SevenDayPerson::getId, userRecord.getId())
                                .setSql("square_like_num = square_like_num + 1"));
            } else if (squareRecord.getLikeState() == null || squareRecord.getLikeState() != 1) {
                // Bug修复: 仅当之前未心动时才更新和递增计数
                // 原代码无条件setLikeState(1)并递增squareLikeNum，导致重复心动多次计数
                squareRecord.setLikeState(1);
                squareRecord.setUpdateTime(LocalDateTime.now());
                sevenDaySquareMapper.updateById(squareRecord);

                // 心动次数+1(原子操作)
                sevenDayPersonMapper.update(null,
                        new LambdaUpdateWrapper<SevenDayPerson>()
                                .eq(SevenDayPerson::getId, userRecord.getId())
                                .setSql("square_like_num = square_like_num + 1"));
            }
            // 如果squareRecord已存在且likeState==1，说明已心动过，不重复计数
        } else {
            // 取消心动
            if (squareRecord != null) {
                squareRecord.setLikeState(0);
                squareRecord.setUpdateTime(LocalDateTime.now());
                sevenDaySquareMapper.updateById(squareRecord);
                // 修复Bug#8: 取消心动时递减squareLikeNum (原子操作, GREATEST防负数)
                sevenDayPersonMapper.update(null,
                        new LambdaUpdateWrapper<SevenDayPerson>()
                                .eq(SevenDayPerson::getId, userRecord.getId())
                                .setSql("square_like_num = GREATEST(0, square_like_num - 1)"));
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("squareRecord", squareRecord);
        // 修复Bug#9: 重新查询DB获取准确的squareLikeNum，避免返回过期值
        SevenDayPerson updatedRecord = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getId, userRecord.getId()));
        result.put("squareLikeNum", updatedRecord != null && updatedRecord.getSquareLikeNum() != null
                ? updatedRecord.getSquareLikeNum() : 0);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> sevenDayJudgeLikeState(String userId, Integer schoolId, String batchNum,
                                                        String targetUserId) {
        SevenDayPerson userRecord = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, userId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));
        if (userRecord == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未报名七日情侣");
        }

        // 查找对方是否也心动了我
        SevenDaySquare targetSquare = sevenDaySquareMapper.selectOne(
                new LambdaQueryWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, targetUserId)
                        .eq(SevenDaySquare::getSchoolId, schoolId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .eq(SevenDaySquare::getTargetUserId, userId)
                        .eq(SevenDaySquare::getLikeState, 1));

        Map<String, Object> result = new HashMap<>();
        result.put("squareState", 1);
        int pairState = 0;

        if (targetSquare != null) {
            // BUG-6修复(1): 校验自身心动记录存在且有效 — 原实现仅凭对方单方面心动，
            // 任何被心动者直接调用judge-like即可完成配对
            SevenDaySquare mySquare = sevenDaySquareMapper.selectOne(
                    new LambdaQueryWrapper<SevenDaySquare>()
                            .eq(SevenDaySquare::getUserId, userId)
                            .eq(SevenDaySquare::getSchoolId, schoolId)
                            .eq(SevenDaySquare::getBatchNum, batchNum)
                            .eq(SevenDaySquare::getTargetUserId, targetUserId)
                            .eq(SevenDaySquare::getLikeState, 1));
            if (mySquare == null) {
                result.put("pairState", 0);
                result.put("message", "尚未心动对方，无法配对");
                return result;
            }

            // BUG-6修复(2): 校验当前用户是否已在本批次与其他人配对 — 唯一键uk_seven_day_couple_pair
            // 只能防"同一对"重复插入，防不住同一人出现在多对中；多重配对会使getUserInfo的selectOne
            // 命中多行抛TooManyResultsException，用户信息接口持续500
            SevenDayCouple myExistingCouple = sevenDayCoupleMapper.selectOne(
                    new LambdaQueryWrapper<SevenDayCouple>()
                            .eq(SevenDayCouple::getSchoolId, schoolId)
                            .eq(SevenDayCouple::getBatchNum, batchNum)
                            .and(w -> w.eq(SevenDayCouple::getBoyUserId, userId)
                                    .or().eq(SevenDayCouple::getGirlUserId, userId)));
            if (myExistingCouple != null
                    && !java.util.Objects.equals(myExistingCouple.getBoyUserId(), targetUserId)
                    && !java.util.Objects.equals(myExistingCouple.getGirlUserId(), targetUserId)) {
                result.put("pairState", 2);
                result.put("message", "你已和其他人配对");
                return result;
            }

            // Bug#81修复: 检查目标用户是否已经和其他人配对
            SevenDayCouple targetExistingCouple = sevenDayCoupleMapper.selectOne(
                    new LambdaQueryWrapper<SevenDayCouple>()
                            .eq(SevenDayCouple::getSchoolId, schoolId)
                            .eq(SevenDayCouple::getBatchNum, batchNum)
                            .and(w -> w.eq(SevenDayCouple::getBoyUserId, targetUserId)
                                    .or().eq(SevenDayCouple::getGirlUserId, targetUserId)));
            if (targetExistingCouple != null
                    && !java.util.Objects.equals(targetExistingCouple.getBoyUserId(), userId)
                    && !java.util.Objects.equals(targetExistingCouple.getGirlUserId(), userId)) {
                result.put("pairState", 2);
                result.put("message", "对方已和其他人配对");
                return result;
            }

            // 双向心动 → 创建配对
            String boyUserId, girlUserId;
            if ("男".equals(userRecord.getSex())) {
                boyUserId = userId;
                girlUserId = targetUserId;
            } else {
                girlUserId = userId;
                boyUserId = targetUserId;
            }

            // INFRA-008修复: 七日情侣配对无CAS — 使用try-catch DuplicateKeyException防止并发重复配对
            SevenDayCouple existingCouple = sevenDayCoupleMapper.selectOne(
                    new LambdaQueryWrapper<SevenDayCouple>()
                            .eq(SevenDayCouple::getBoyUserId, boyUserId)
                            .eq(SevenDayCouple::getGirlUserId, girlUserId)
                            .eq(SevenDayCouple::getBatchNum, batchNum)
                            .eq(SevenDayCouple::getSchoolId, schoolId));
            if (existingCouple == null) {
                SevenDayCouple couple = new SevenDayCouple();
                couple.setId(IdUtils.generateOrderedId());
                couple.setSchoolId(schoolId);
                couple.setBatchNum(batchNum);
                couple.setBoyUserId(boyUserId);
                couple.setGirlUserId(girlUserId);
                couple.setSquarePair(1);
                couple.setCreateTime(LocalDateTime.now());
                couple.setUpdateTime(LocalDateTime.now());
                try {
                    sevenDayCoupleMapper.insert(couple);
                } catch (DuplicateKeyException e) {
                    // 并发配对，唯一约束兜底 — 已被其他请求配对，视为幂等成功
                    log.info("七日情侣并发配对去重: boy={}, girl={}", boyUserId, girlUserId);
                    pairState = 1;
                    result.put("pairState", pairState);
                    return result;
                }

                // 取消双方其他心动记录
                sevenDaySquareMapper.update(null,
                        new LambdaUpdateWrapper<SevenDaySquare>()
                                .eq(SevenDaySquare::getUserId, userId)
                                .eq(SevenDaySquare::getBatchNum, batchNum)
                                .ne(SevenDaySquare::getTargetUserId, targetUserId)
                                .set(SevenDaySquare::getLikeState, 0));
                sevenDaySquareMapper.update(null,
                        new LambdaUpdateWrapper<SevenDaySquare>()
                                .eq(SevenDaySquare::getUserId, targetUserId)
                                .eq(SevenDaySquare::getBatchNum, batchNum)
                                .ne(SevenDaySquare::getTargetUserId, userId)
                                .set(SevenDaySquare::getLikeState, 0));

                // 更新双方报名记录状态
                sevenDayPersonMapper.update(null,
                        new LambdaUpdateWrapper<SevenDayPerson>()
                                .eq(SevenDayPerson::getId, userRecord.getId())
                                .set(SevenDayPerson::getSquarePairState, 1)
                                .set(SevenDayPerson::getSquarePopupState, 1));
                SevenDayPerson targetPerson = sevenDayPersonMapper.selectOne(
                        new LambdaQueryWrapper<SevenDayPerson>()
                                .eq(SevenDayPerson::getUserId, targetUserId)
                                .eq(SevenDayPerson::getSchoolId, schoolId)
                                .eq(SevenDayPerson::getBatchNum, batchNum));
                if (targetPerson != null) {
                    sevenDayPersonMapper.update(null,
                            new LambdaUpdateWrapper<SevenDayPerson>()
                                    .eq(SevenDayPerson::getId, targetPerson.getId())
                                    .set(SevenDayPerson::getSquarePairState, 1)
                                    .set(SevenDayPerson::getSquarePopupState, 0));
                }

                pairState = 1;
                log.info("七日情侣心动广场配对成功: boy={}, girl={}", boyUserId, girlUserId);
            }
        }

        result.put("pairState", pairState);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void sevenDayQuitSquare(String userId, Integer schoolId, String batchNum) {
        SevenDayPerson person = sevenDayPersonMapper.selectOne(
                new LambdaQueryWrapper<SevenDayPerson>()
                        .eq(SevenDayPerson::getUserId, userId)
                        .eq(SevenDayPerson::getSchoolId, schoolId)
                        .eq(SevenDayPerson::getBatchNum, batchNum));
        if (person == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未报名七日情侣");
        }

        person.setSquareState(0);
        person.setUpdateTime(LocalDateTime.now());
        sevenDayPersonMapper.updateById(person);

        // 取消所有心动记录
        // BUG-13修复: 先统计有效心动(likeState=1)记录数，置0后同步递减square_like_num
        // (sevenDayLikePerson心动/取消心动均同步维护该计数，退出广场一次性置0却不递减会导致计数永久虚高)
        long activeLikeCount = sevenDaySquareMapper.selectCount(
                new LambdaQueryWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, userId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .eq(SevenDaySquare::getLikeState, 1));
        sevenDaySquareMapper.update(null,
                new LambdaUpdateWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, userId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .set(SevenDaySquare::getLikeState, 0));
        if (activeLikeCount > 0) {
            sevenDayPersonMapper.update(null,
                    new LambdaUpdateWrapper<SevenDayPerson>()
                            .eq(SevenDayPerson::getId, person.getId())
                            .setSql("square_like_num = GREATEST(0, square_like_num - " + activeLikeCount + ")"));
        }
        log.info("退出心动广场: userId={}, cancelledLikes={}", userId, activeLikeCount);
    }

    @Override
    public Object sevenDayGetMyLikes(String userId, Integer schoolId, String batchNum) {
        return sevenDaySquareMapper.selectList(
                new LambdaQueryWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, userId)
                        .eq(SevenDaySquare::getSchoolId, schoolId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .eq(SevenDaySquare::getLikeState, 1));
    }

    @Override
    public Object sevenDayGetWhoLikesMe(String userId, Integer schoolId, String batchNum) {
        return sevenDaySquareMapper.selectList(
                new LambdaQueryWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getTargetUserId, userId)
                        .eq(SevenDaySquare::getSchoolId, schoolId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .eq(SevenDaySquare::getLikeState, 1));
    }

    // ====================== 邀请码抽奖 ======================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> inviteLotteryGetInfo(String userId, Integer schoolId) {
        // 获取进行中的抽奖活动
        InviteCodeLottery lottery = inviteCodeLotteryMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeLottery>()
                        .eq(InviteCodeLottery::getSchoolId, schoolId)
                        .eq(InviteCodeLottery::getState, 1)
                        .orderByDesc(InviteCodeLottery::getCreateTime)
                        .last("LIMIT 1"));

        Map<String, Object> result = new HashMap<>();
        if (lottery == null) {
            result.put("hasLottery", false);
            result.put("message", "暂无进行中的抽奖活动");
            return result;
        }
        result.put("hasLottery", true);
        result.put("lottery", lottery);

        // 获取或创建参与者记录
        InviteCodeParticipant participant = inviteCodeParticipantMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                        .eq(InviteCodeParticipant::getUserId, userId));

        if (participant == null) {
            participant = new InviteCodeParticipant();
            participant.setId(IdUtils.generateOrderedId());
            participant.setLotteryId(lottery.getId());
            participant.setUserId(userId);
            // 修复Bug#24: 邀请码生成增加去重检查，避免碰撞
            String invitationCode;
            int retry = 0;
            do {
                invitationCode = IdUtils.generateOrderedId().substring(0, 8).toUpperCase();
                retry++;
                if (retry > 5) break; // 防止死循环
            } while (inviteCodeParticipantMapper.selectOne(
                    new LambdaQueryWrapper<InviteCodeParticipant>()
                            .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                            .eq(InviteCodeParticipant::getInvitationCode, invitationCode)) != null);
            participant.setInvitationCode(invitationCode);
            participant.setHaveInvited(0);
            participant.setTokenCount(1); // 默认1个抽奖码
            participant.setIsWinner(0);
            participant.setCreateTime(LocalDateTime.now());
            participant.setUpdateTime(LocalDateTime.now());
            // Bug#77修复: 并发请求可能同时创建参与者记录，使用DuplicateKeyException兜底
            try {
                inviteCodeParticipantMapper.insert(participant);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发创建，重新查询已创建的记录
                participant = inviteCodeParticipantMapper.selectOne(
                        new LambdaQueryWrapper<InviteCodeParticipant>()
                                .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                                .eq(InviteCodeParticipant::getUserId, userId));
            }
            log.info("邀请码抽奖参与者创建: userId={}, code={}", userId, participant.getInvitationCode());
        }

        result.put("participant", participant);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> inviteLotteryEnterCode(String userId, Integer schoolId, String inputCode) {
        Map<String, Object> result = new HashMap<>();

        // 获取抽奖活动
        InviteCodeLottery lottery = inviteCodeLotteryMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeLottery>()
                        .eq(InviteCodeLottery::getSchoolId, schoolId)
                        .eq(InviteCodeLottery::getState, 1)
                        .orderByDesc(InviteCodeLottery::getCreateTime)
                        .last("LIMIT 1"));
        if (lottery == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "暂无进行中的抽奖活动");
        }

        // 获取当前用户参与者记录
        InviteCodeParticipant participant = inviteCodeParticipantMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                        .eq(InviteCodeParticipant::getUserId, userId));
        if (participant == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "请先进入抽奖页面");
        }

        // 判断是否已输入过邀请码
        if (participant.getHaveInvited() != null && participant.getHaveInvited() == 1) {
            result.put("code", 1);
            result.put("message", "已输入过邀请码");
            return result;
        }

        // 验证邀请码是否有效
        InviteCodeParticipant inviter = inviteCodeParticipantMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                        .eq(InviteCodeParticipant::getInvitationCode, inputCode));
        if (inviter == null) {
            result.put("code", 2);
            result.put("message", "邀请码无效");
            return result;
        }
        if (inviter.getUserId().equals(userId)) {
            result.put("code", 3);
            result.put("message", "不能输入自己的邀请码");
            return result;
        }

        // 双方各获得1个额外抽奖码(原子操作)
        // BUG-7修复: 更新加CAS守卫 eq(haveInvited,0) 并检查影响行数 — 原check-then-act非原子，
        // 并发携带两个不同有效邀请码可都通过检查，重复+1刷抽奖码(开奖按token_count加权)
        int affected = inviteCodeParticipantMapper.update(null,
                new LambdaUpdateWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getId, participant.getId())
                        .eq(InviteCodeParticipant::getHaveInvited, 0)
                        .set(InviteCodeParticipant::getHaveInvited, 1)
                        .set(InviteCodeParticipant::getInviterUserId, inviter.getUserId())
                        .setSql("token_count = token_count + 1"));
        if (affected == 0) {
            result.put("code", 1);
            result.put("message", "已输入过邀请码");
            return result;
        }

        // 仅在自己首次输入成功(CAS影响行数=1)时才给邀请人+1
        inviteCodeParticipantMapper.update(null,
                new LambdaUpdateWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getId, inviter.getId())
                        .setSql("token_count = token_count + 1"));

        result.put("code", 0);
        result.put("message", "邀请码验证成功，双方各获得1个额外抽奖码");
        log.info("邀请码抽奖 — 邀请码验证成功: userId={}, inviterId={}", userId, inviter.getUserId());
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> inviteLotteryDraw(String userId, Integer schoolId) {
        InviteCodeLottery lottery = inviteCodeLotteryMapper.selectOne(
                new LambdaQueryWrapper<InviteCodeLottery>()
                        .eq(InviteCodeLottery::getSchoolId, schoolId)
                        .eq(InviteCodeLottery::getState, 1)
                        .orderByDesc(InviteCodeLottery::getCreateTime)
                        .last("LIMIT 1"));
        if (lottery == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "暂无进行中的抽奖活动");
        }
        if (!java.util.Objects.equals(lottery.getCreatorId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权开奖");
        }

        // CAS原子抢锁
        int locked = inviteCodeLotteryMapper.update(null,
                new LambdaUpdateWrapper<InviteCodeLottery>()
                        .eq(InviteCodeLottery::getId, lottery.getId())
                        .eq(InviteCodeLottery::getState, 1)
                        .set(InviteCodeLottery::getState, 0)
                        .set(InviteCodeLottery::getDrawTime, LocalDateTime.now()));
        if (locked == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖已开奖或不存在");
        }

        // 获取所有参与者，按token_count构建抽奖池
        List<InviteCodeParticipant> participants = inviteCodeParticipantMapper.selectList(
                new LambdaQueryWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getLotteryId, lottery.getId()));

        // BUG-P2-9修复: 改用加权随机算法，O(n)时间O(1)空间，避免token_count展开到内存List导致OOM
        // 原实现将每个参与者的userId按token_count展开到weightedPool List，10000人参与时内存膨胀
        int totalWeight = 0;
        for (InviteCodeParticipant p : participants) {
            int tokens = p.getTokenCount() != null ? p.getTokenCount() : 1;
            totalWeight += tokens;
        }

        // 随机选1个中奖者(可根据需要扩展为多名)
        Map<String, Object> result = new HashMap<>();
        if (totalWeight > 0) {
            // 加权随机: 生成[0, totalWeight)的随机数，遍历累加权重定位中签者
            // BUG-P2-48修复: 改用 SecureRandom 替代 ThreadLocalRandom，防止抽奖随机数被预测
            // 抽奖涉及真实奖品（积分/实物），ThreadLocalRandom 可被攻击者通过预测随机数提高中奖概率
            int randomWeight = SECURE_RANDOM.nextInt(totalWeight);
            String winnerId = null;
            int accumulatedWeight = 0;
            for (InviteCodeParticipant p : participants) {
                int tokens = p.getTokenCount() != null ? p.getTokenCount() : 1;
                accumulatedWeight += tokens;
                if (randomWeight < accumulatedWeight) {
                    winnerId = p.getUserId();
                    break;
                }
            }

            // 标记中奖者
            inviteCodeParticipantMapper.update(null,
                    new LambdaUpdateWrapper<InviteCodeParticipant>()
                            .eq(InviteCodeParticipant::getLotteryId, lottery.getId())
                            .eq(InviteCodeParticipant::getUserId, winnerId)
                            .set(InviteCodeParticipant::getIsWinner, 1));

            result.put("winnerId", winnerId);
            result.put("totalParticipants", participants.size());
            result.put("totalTokens", totalWeight);
            log.info("邀请码抽奖开奖: lotteryId={}, winner={}", lottery.getId(), winnerId);
        } else {
            result.put("winnerId", null);
            result.put("message", "无参与者");
        }

        return result;
    }

    // ====================== 管理端查询 ======================

    @Override
    public Page<InviteCodeParticipant> pageInviteCodeParticipants(String lotteryId, int page, int pageSize,
                                                                  Integer callerSchoolId) {
        if (!StringUtils.hasText(lotteryId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖活动ID不能为空");
        }
        InviteCodeLottery lottery = inviteCodeLotteryMapper.selectById(lotteryId);
        if (lottery == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "邀请码抽奖活动不存在");
        }
        // 学校租户校验: 非超管（callerSchoolId 非空）只能查看本校活动
        if (callerSchoolId != null && !callerSchoolId.equals(lottery.getSchoolId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权查看其他学校的抽奖活动");
        }
        return inviteCodeParticipantMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getLotteryId, lotteryId)
                        .orderByDesc(InviteCodeParticipant::getCreateTime));
    }

    @Override
    public Page<SevenDayCouple> pageSevenDayCouples(int page, int pageSize, Integer schoolId, String batchNum) {
        LambdaQueryWrapper<SevenDayCouple> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(SevenDayCouple::getSchoolId, schoolId);
        }
        if (StringUtils.hasText(batchNum)) {
            wrapper.eq(SevenDayCouple::getBatchNum, batchNum);
        }
        wrapper.orderByDesc(SevenDayCouple::getCreateTime);
        return sevenDayCoupleMapper.selectPage(new Page<>(page, pageSize), wrapper);
    }
}
