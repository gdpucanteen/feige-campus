package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.social.entity.BlindBoxRecord;
import com.feige.service.domain.social.entity.BlindBoxUnpackRecord;
import com.feige.service.domain.social.entity.InviteCodeLottery;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.entity.SevenDayCouple;
import com.feige.service.domain.social.entity.SevenDayPerson;
import com.feige.service.domain.social.entity.SevenDaySquare;
import com.feige.service.domain.social.mapper.BlindBoxRecordMapper;
import com.feige.service.domain.social.mapper.BlindBoxUnpackRecordMapper;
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
 * 迁移自旧系统云函数: blindBoxSQL + sevenDayCoupleSQL + luckDrawSQL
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

    private final BlindBoxRecordMapper blindBoxRecordMapper;
    private final BlindBoxUnpackRecordMapper blindBoxUnpackRecordMapper;
    private final SevenDayPersonMapper sevenDayPersonMapper;
    private final SevenDayCoupleMapper sevenDayCoupleMapper;
    private final SevenDaySquareMapper sevenDaySquareMapper;
    private final InviteCodeLotteryMapper inviteCodeLotteryMapper;
    private final InviteCodeParticipantMapper inviteCodeParticipantMapper;

    // ====================== 盲盒社交 ======================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> blindBoxJoin(String userId, Integer schoolId, String sex,
                                             String batchNumber, String nickName) {
        if (!StringUtils.hasText(sex) || !StringUtils.hasText(batchNumber)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "性别和批次号不能为空");
        }

        // 查找当前批次的记录
        BlindBoxRecord existing = blindBoxRecordMapper.selectOne(
                new LambdaQueryWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getUserId, userId)
                        .eq(BlindBoxRecord::getSchoolId, schoolId)
                        .eq(BlindBoxRecord::getBatchNumber, batchNumber));

        if (existing != null) {
            // 已有记录，更新性别
            existing.setSex(sex);
            existing.setUpdateTime(LocalDateTime.now());
            blindBoxRecordMapper.updateById(existing);
            log.info("盲盒记录更新: userId={}, sex={}", userId, sex);
        } else {
            // 新增记录
            BlindBoxRecord record = new BlindBoxRecord();
            record.setId(IdUtils.generateId());
            record.setUserId(userId);
            record.setSchoolId(schoolId);
            record.setBatchNumber(batchNumber);
            record.setSex(sex);
            record.setOpenCount(1);
            record.setSelectedCount(0);
            record.setForwardCount(0);
            record.setShareCount(0);
            record.setState(1);
            record.setNickName(nickName);
            record.setCreateTime(LocalDateTime.now());
            record.setUpdateTime(LocalDateTime.now());
            blindBoxRecordMapper.insert(record);
            log.info("盲盒记录创建: userId={}, schoolId={}, batch={}", userId, schoolId, batchNumber);
        }

        return blindBoxGetRecord(userId, schoolId, batchNumber);
    }

    @Override
    public Map<String, Object> blindBoxGetRecord(String userId, Integer schoolId, String batchNumber) {
        BlindBoxRecord record = blindBoxRecordMapper.selectOne(
                new LambdaQueryWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getUserId, userId)
                        .eq(BlindBoxRecord::getSchoolId, schoolId)
                        .eq(BlindBoxRecord::getBatchNumber, batchNumber));

        Map<String, Object> result = new HashMap<>();
        result.put("record", record);
        result.put("hasRecord", record != null);
        return result;
    }

@Override
@Transactional(rollbackFor = Exception.class)
@SuppressWarnings("java:S2245") // 盲盒游戏随机不涉及安全令牌
public Map<String, Object> blindBoxUnpack(String userId, Integer schoolId, String sex,
                                               String batchNumber, int selectLimit) {
        // 获取用户记录
        BlindBoxRecord userRecord = blindBoxRecordMapper.selectOne(
                new LambdaQueryWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getUserId, userId)
                        .eq(BlindBoxRecord::getSchoolId, schoolId)
                        .eq(BlindBoxRecord::getBatchNumber, batchNumber));

        Map<String, Object> result = new HashMap<>();

        if (userRecord == null) {
            result.put("code", 0);
            result.put("message", "请先加入盲盒");
            return result;
        }

        // 检查拆盒次数
        if (userRecord.getOpenCount() == null || userRecord.getOpenCount() <= 0) {
            result.put("code", 10);
            result.put("message", "没有拆盒机会了");
            return result;
        }

        // Bug#79修复: unpackRecords查询应限定schoolId，避免跨校数据加载
        List<BlindBoxUnpackRecord> unpackRecords = blindBoxUnpackRecordMapper.selectList(
                new LambdaQueryWrapper<BlindBoxUnpackRecord>()
                        .eq(BlindBoxUnpackRecord::getUserId, userId)
                        .eq(BlindBoxUnpackRecord::getSchoolId, schoolId));

        Set<String> unpackedUserIds = new HashSet<>();
        for (BlindBoxUnpackRecord r : unpackRecords) {
            unpackedUserIds.add(r.getSelectUserId());
        }

        // SVC-026修复: 性别匹配异常 — null/非二元性别时返回"无匹配"而非默认"男"
        String targetSex;
        if ("男".equals(sex)) {
            targetSex = "女";
        } else if ("女".equals(sex)) {
            targetSex = "男";
        } else {
            // 非法或非二元性别，无匹配
            result.put("code", 20);
            result.put("message", "性别参数无效，暂无可拆的盲盒");
            return result;
        }
        List<BlindBoxRecord> pool = blindBoxRecordMapper.selectList(
                new LambdaQueryWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getSex, targetSex)
                        .eq(BlindBoxRecord::getSchoolId, schoolId)
                        .eq(BlindBoxRecord::getBatchNumber, batchNumber)
                        .eq(BlindBoxRecord::getState, 1)
                        .lt(BlindBoxRecord::getSelectedCount, selectLimit));

        // 过滤掉自己 + 已拆过的
        List<BlindBoxRecord> candidates = new ArrayList<>();
        for (BlindBoxRecord r : pool) {
            if (!java.util.Objects.equals(r.getUserId(), userId) && !unpackedUserIds.contains(r.getUserId())) {
                candidates.add(r);
            }
        }

        if (candidates.isEmpty()) {
            // 没有符合条件的盲盒
            result.put("code", 20);
            result.put("message", "暂无可拆的盲盒");
            return result;
        }

        // BUG-P2-10修复: 盲盒匹配增加活跃度加权 — updateTime越近权重越高
        // 性别偏好过滤、同校优先已在上方查询条件中实现
        // 使用加权随机算法: 基于updateTime计算权重，越活跃的用户被选中概率越高
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        int totalBoxWeight = 0;
        List<Integer> weights = new ArrayList<>();
        for (BlindBoxRecord r : candidates) {
            // 权重 = max(1, 30 - 距今天数) — 30天内活跃的记录权重递减，最低为1
            int daysSinceUpdate = 30;
            if (r.getUpdateTime() != null) {
                daysSinceUpdate = (int) java.time.Duration.between(r.getUpdateTime(), now).toDays();
                if (daysSinceUpdate < 0) daysSinceUpdate = 0;
            }
            int weight = Math.max(1, 30 - daysSinceUpdate);
            weights.add(weight);
            totalBoxWeight += weight;
        }

        // 加权随机选择
        BlindBoxRecord selected;
        if (totalBoxWeight > 0) {
            int randomBoxWeight = java.util.concurrent.ThreadLocalRandom.current().nextInt(totalBoxWeight);
            int accumulatedBoxWeight = 0;
            int selectedIndex = 0;
            for (int i = 0; i < candidates.size(); i++) {
                accumulatedBoxWeight += weights.get(i);
                if (randomBoxWeight < accumulatedBoxWeight) {
                    selectedIndex = i;
                    break;
                }
            }
            selected = candidates.get(selectedIndex);
        } else {
            // 降级: 纯随机
            selected = candidates.get(
                    java.util.concurrent.ThreadLocalRandom.current().nextInt(candidates.size()));
        }

        // 修复Bug#7: 扣减拆盒次数(原子操作) — 加GREATEST防负数 + CAS条件
        int affected = blindBoxRecordMapper.update(null,
                new LambdaUpdateWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getId, userRecord.getId())
                        .gt(BlindBoxRecord::getOpenCount, 0)
                        .setSql("open_count = GREATEST(0, open_count - 1)"));
        if (affected == 0) {
            result.put("code", 10);
            result.put("message", "拆盒机会已用完");
            return result;
        }

        // 被选次数+1(原子操作)
        blindBoxRecordMapper.update(null,
                new LambdaUpdateWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getId, selected.getId())
                        .setSql("selected_count = selected_count + 1"));

        result.put("code", 0);
        result.put("selectedUserId", selected.getUserId());
        result.put("selectedNickName", selected.getNickName());
        log.info("盲盒拆盒成功: userId={}, selectedUserId={}", userId, selected.getUserId());
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void blindBoxConfirmUnpack(String userId, Integer schoolId, String batchNumber,
                                       Map<String, Object> selectUserInfo) {
        // Bug#80修复: 对selectUserInfo做基本验证，防止XSS/注入
        if (selectUserInfo == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "拆盒信息不能为空");
        }
        String selectUserId = (String) selectUserInfo.get("selectUserId");
        if (selectUserId == null || selectUserId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "被选用户ID不能为空");
        }
        // SVC-027修复: 改用Jsoup统一XSS过滤，与其他Service一致
        java.util.function.Function<String, String> sanitize = s ->
                (s == null) ? null : org.jsoup.Jsoup.clean(s, org.jsoup.safety.Safelist.relaxed());
        BlindBoxUnpackRecord record = new BlindBoxUnpackRecord();
        record.setId(IdUtils.generateId());
        record.setUserId(userId);
        record.setSelectUserId(selectUserId);
        record.setSelectUserNickName(sanitize.apply((String) selectUserInfo.get("selectUserNickName")));
        // SVC-028修复: 头图也需XSS清洗，防止恶意图片URL中嵌入脚本
        record.setSelectUserHeadImg(sanitize.apply((String) selectUserInfo.get("selectUserHeadImg")));
        record.setSelectUserGrade(sanitize.apply((String) selectUserInfo.get("selectUserGrade")));
        record.setSelectUserDegree(sanitize.apply((String) selectUserInfo.get("selectUserDegree")));
        record.setSelectUserInstitute(sanitize.apply((String) selectUserInfo.get("selectUserInstitute")));
        record.setSelectUserDeclaration(sanitize.apply((String) selectUserInfo.get("selectUserDeclaration")));
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        blindBoxUnpackRecordMapper.insert(record);
        log.info("盲盒拆盒记录保存: userId={}, selectUserId={}", userId, record.getSelectUserId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> blindBoxForward(String userId, Integer schoolId, String batchNumber) {
        BlindBoxRecord record = getBlindBoxRecord(userId, schoolId, batchNumber);
        Map<String, Object> result = new HashMap<>();
        int code = 0;

        if (record.getForwardCount() != null && record.getForwardCount() > 0) {
            code = 30; // 已转发过
            blindBoxRecordMapper.update(null,
                    new LambdaUpdateWrapper<BlindBoxRecord>()
                            .eq(BlindBoxRecord::getId, record.getId())
                            .setSql("forward_count = forward_count + 1"));
        } else {
            // Bug#75修复: 首次转发使用CAS(forward_count=0条件)防止并发双倍奖励open_count
            int affected = blindBoxRecordMapper.update(null,
                    new LambdaUpdateWrapper<BlindBoxRecord>()
                            .eq(BlindBoxRecord::getId, record.getId())
                            .eq(BlindBoxRecord::getForwardCount, 0)
                            .setSql("forward_count = forward_count + 1")
                            .setSql("open_count = open_count + 1"));
            if (affected == 0) {
                // CAS失败说明已被并发处理为已转发
                code = 30;
                blindBoxRecordMapper.update(null,
                        new LambdaUpdateWrapper<BlindBoxRecord>()
                                .eq(BlindBoxRecord::getId, record.getId())
                                .setSql("forward_count = forward_count + 1"));
            }
        }

        result.put("code", code);
        result.put("record", getBlindBoxRecord(userId, schoolId, batchNumber));
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> blindBoxShare(String userId, Integer schoolId, String batchNumber) {
        BlindBoxRecord record = getBlindBoxRecord(userId, schoolId, batchNumber);
        Map<String, Object> result = new HashMap<>();
        int code = 0;

        if (record.getShareCount() != null && record.getShareCount() > 0) {
            code = 40; // 已分享过
            blindBoxRecordMapper.update(null,
                    new LambdaUpdateWrapper<BlindBoxRecord>()
                            .eq(BlindBoxRecord::getId, record.getId())
                            .setSql("share_count = share_count + 1"));
        } else {
            // Bug#76修复: 首次分享使用CAS(share_count=0条件)防止并发双倍奖励open_count
            int affected = blindBoxRecordMapper.update(null,
                    new LambdaUpdateWrapper<BlindBoxRecord>()
                            .eq(BlindBoxRecord::getId, record.getId())
                            .eq(BlindBoxRecord::getShareCount, 0)
                            .setSql("share_count = share_count + 1")
                            .setSql("open_count = open_count + 1"));
            if (affected == 0) {
                // CAS失败说明已被并发处理为已分享
                code = 40;
                blindBoxRecordMapper.update(null,
                        new LambdaUpdateWrapper<BlindBoxRecord>()
                                .eq(BlindBoxRecord::getId, record.getId())
                                .setSql("share_count = share_count + 1"));
            }
        }

        result.put("code", code);
        result.put("record", getBlindBoxRecord(userId, schoolId, batchNumber));
        return result;
    }

    @Override
    public Object blindBoxGetUnpackRecords(String userId) {
        return blindBoxUnpackRecordMapper.selectList(
                new LambdaQueryWrapper<BlindBoxUnpackRecord>()
                        .eq(BlindBoxUnpackRecord::getUserId, userId)
                        .orderByDesc(BlindBoxUnpackRecord::getCreateTime));
    }

    private BlindBoxRecord getBlindBoxRecord(String userId, Integer schoolId, String batchNumber) {
        BlindBoxRecord record = blindBoxRecordMapper.selectOne(
                new LambdaQueryWrapper<BlindBoxRecord>()
                        .eq(BlindBoxRecord::getUserId, userId)
                        .eq(BlindBoxRecord::getSchoolId, schoolId)
                        .eq(BlindBoxRecord::getBatchNumber, batchNumber));
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "盲盒记录不存在");
        }
        return record;
    }

    // ====================== 七日情侣 ======================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> sevenDaySignup(String userId, Integer schoolId, String batchNum,
                                                String sex, String education) {
        if (!StringUtils.hasText(sex) || !StringUtils.hasText(education) || !StringUtils.hasText(batchNum)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "性别/学历/批次号不能为空");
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
        person.setId(IdUtils.generateId());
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
                squareRecord.setId(IdUtils.generateId());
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
                couple.setId(IdUtils.generateId());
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
        sevenDaySquareMapper.update(null,
                new LambdaUpdateWrapper<SevenDaySquare>()
                        .eq(SevenDaySquare::getUserId, userId)
                        .eq(SevenDaySquare::getBatchNum, batchNum)
                        .set(SevenDaySquare::getLikeState, 0));
        log.info("退出心动广场: userId={}", userId);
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
            participant.setId(IdUtils.generateId());
            participant.setLotteryId(lottery.getId());
            participant.setUserId(userId);
            // 修复Bug#24: 邀请码生成增加去重检查，避免碰撞
            String invitationCode;
            int retry = 0;
            do {
                invitationCode = IdUtils.generateId().substring(0, 8).toUpperCase();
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
        inviteCodeParticipantMapper.update(null,
                new LambdaUpdateWrapper<InviteCodeParticipant>()
                        .eq(InviteCodeParticipant::getId, participant.getId())
                        .set(InviteCodeParticipant::getHaveInvited, 1)
                        .set(InviteCodeParticipant::getInviterUserId, inviter.getUserId())
                        .setSql("token_count = token_count + 1"));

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
    @SuppressWarnings("java:S2245") // 抽奖游戏随机不涉及安全令牌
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
            int randomWeight = new java.security.SecureRandom().nextInt(totalWeight);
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
}
