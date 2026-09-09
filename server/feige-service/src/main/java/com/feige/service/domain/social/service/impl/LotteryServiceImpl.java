package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.entity.LotteryParticipant;
import com.feige.service.domain.social.entity.LotteryPrize;
import com.feige.service.domain.social.mapper.LotteryActivityMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.social.service.LotteryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 抽奖Service实现
 * 重构: 从 LotteryController 迁入全部业务逻辑，Controller 仅做路由
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LotteryServiceImpl extends ServiceImpl<LotteryActivityMapper, LotteryActivity> implements LotteryService {

    private final LotteryPrizeMapper lotteryPrizeMapper;
    private final LotteryParticipantMapper lotteryParticipantMapper;
    // BUG-12修复: 注入ContentService用于校验帖子归属
    private final ContentService contentService;

    /**
     * P0-3: 通知生产者 — 中奖通知。
     * 字段注入保持既有测试构造方式兼容（Lottery 相关测试按位置参数 new 本类）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

    /** P0-3: 单次开奖最多通知的中奖人数（防大批量开奖刷屏/MQ洪峰，超出部分仅记录日志） */
    private static final int WINNER_NOTIFY_CAP = 200;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String createLottery(String userId, String contentId, Integer schoolId,
                                String title, String description, String joinCondition,
                                Integer minParticipants, String deadlineStr,
                                List<Map<String, Object>> prizesData) {
        if (schoolId == null || schoolId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "school context is required");
        }
        if (!StringUtils.hasText(contentId) || !StringUtils.hasText(title)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "帖子ID和标题不能为空");
        }

        // BUG-12修复: 校验帖子存在且归属当前用户 — 原实现接受任意contentId，
        // 任何用户可对他人帖子创建抽奖(内容注入/误导)
        Content content = contentService.getContentById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!java.util.Objects.equals(content.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能为自己的帖子创建抽奖");
        }
        // BUG-12修复: 查重 — 一帖一抽奖，同一contentId创建第二条记录会使getLotteryByContentId的
        // getOne命中多行抛TooManyResultsException，查询接口永久500
        long existingLotteryCount = count(new LambdaQueryWrapper<LotteryActivity>()
                .eq(LotteryActivity::getContentId, contentId));
        if (existingLotteryCount > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已存在抽奖活动");
        }

        LotteryActivity activity = new LotteryActivity();
        activity.setLotteryId(IdUtils.generateOrderedId());
        activity.setContentId(contentId);
        activity.setSchoolId(schoolId);
        activity.setUserId(userId);
        activity.setTitle(title);
        activity.setDescription(description);
        activity.setJoinCondition(joinCondition);
        activity.setMinParticipants(minParticipants != null ? minParticipants : 1);
        activity.setState(0);
        activity.setCurrentParticipants(0);
        activity.setTotalWinnerCount(0);
        activity.setCreateTime(LocalDateTime.now());
        activity.setUpdateTime(LocalDateTime.now());
        if (StringUtils.hasText(deadlineStr)) {
            // Bug#86修复: deadline解析增加异常捕获，支持多种日期格式
            try {
                activity.setDeadline(LocalDateTime.parse(deadlineStr.replace(" ", "T")));
            } catch (Exception e) {
                log.warn("deadline解析失败，尝试其他格式: {}", deadlineStr);
                try {
                    // 尝试 "yyyy-MM-dd HH:mm:ss" 格式
                    activity.setDeadline(LocalDateTime.parse(deadlineStr,
                            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
                } catch (Exception e2) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "截止时间格式错误，请使用 yyyy-MM-ddTHH:mm:ss 或 yyyy-MM-dd HH:mm:ss");
                }
            }
        }
        try {
            save(activity);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发兜底: content_id唯一约束(若已建)冲突时返回友好提示
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已存在抽奖活动");
        }

        if (prizesData != null) {
            for (Map<String, Object> p : prizesData) {
                LotteryPrize prize = new LotteryPrize();
                prize.setPrizeId(IdUtils.generateOrderedId());
                prize.setLotteryId(activity.getLotteryId());
                prize.setContentId(contentId);
                prize.setSchoolId(schoolId);
                // Bug#33修复: 使用安全的类型转换，防止Jackson将大数字反序列化为Long导致ClassCastException
                prize.setPrizeLevel(toInt(p.get("prizeLevel")));
                prize.setPrizeName(toString(p.get("prizeName")));
                prize.setPrizeDesc(toString(p.get("prizeDesc")));
                prize.setPrizeImage(toString(p.get("prizeImage")));
                prize.setWinnerCount(toInt(p.get("winnerCount")));
                prize.setCurrentWinnerCount(0);
                prize.setSortOrder(toInt(p.get("sortOrder")));
                prize.setCreateTime(LocalDateTime.now());
                prize.setUpdateTime(LocalDateTime.now());
                lotteryPrizeMapper.insert(prize);
            }
        }

        log.info("创建抽奖活动成功: lotteryId={}, userId={}", activity.getLotteryId(), userId);
        return activity.getLotteryId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void participate(String lotteryId, String userId) {
        LotteryActivity activity = getById(lotteryId);
        if (activity == null) throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        if (activity.getState() == null || activity.getState() != 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖已结束");
        // 修复: 校验截止时间
        if (activity.getDeadline() != null && LocalDateTime.now().isAfter(activity.getDeadline())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖已截止");
        }

        // 幂等校验
        LambdaQueryWrapper<LotteryParticipant> checkWrapper = new LambdaQueryWrapper<LotteryParticipant>()
                .eq(LotteryParticipant::getLotteryId, lotteryId)
                .eq(LotteryParticipant::getUserId, userId);
        if (lotteryParticipantMapper.selectCount(checkWrapper) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已参与过此抽奖");
        }

        LotteryParticipant participant = new LotteryParticipant();
        participant.setId(IdUtils.generateOrderedId());
        participant.setLotteryId(lotteryId);
        participant.setContentId(activity.getContentId());
        participant.setUserId(userId);
        participant.setSchoolId(activity.getSchoolId());
        participant.setIsWinner(0);
        participant.setParticipateTime(LocalDateTime.now());
        try {
            lotteryParticipantMapper.insert(participant);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // A16修复: 唯一索引 (lottery_id, user_id) 兜底，并发时返回友好提示
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已参与过此抽奖");
        }

        // P1修复: 原子更新参与人数时加状态守卫，防止活动已开奖时仍增加参与计数
        int affected = baseMapper.update(null,
                new LambdaUpdateWrapper<LotteryActivity>()
                        .eq(LotteryActivity::getLotteryId, lotteryId)
                        .eq(LotteryActivity::getState, 0)
                        .setSql("current_participants = current_participants + 1"));
        if (affected == 0) {
            // 活动已开奖或取消，回滚参与记录（事务会自动回滚 insert）
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖已结束");
        }

        log.info("用户参与抽奖: lotteryId={}, userId={}", lotteryId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void participate(String lotteryId, String userId, Integer schoolId) {
        ensureTenant(getById(lotteryId), schoolId);
        participate(lotteryId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> drawLottery(String lotteryId, String userId) {
        // Bug#81修复: 先检查所有权再CAS抢锁，避免非创建者锁定活动
        LotteryActivity activity = getById(lotteryId);
        if (activity == null) throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        if (!java.util.Objects.equals(activity.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权开奖");
        }
        // Bug #224修复: 抽奖幂等性已通过CAS原子抢锁(state=0→1)保证，不会重复开奖
        // CAS原子抢锁 — UPDATE SET state=1 WHERE id=? AND state=0
        int locked = baseMapper.update(null,
                new LambdaUpdateWrapper<LotteryActivity>()
                        .eq(LotteryActivity::getLotteryId, lotteryId)
                        .eq(LotteryActivity::getState, 0)
                        .set(LotteryActivity::getState, 1)
                        .set(LotteryActivity::getDrawTime, LocalDateTime.now())
                        .set(LotteryActivity::getUpdateTime, LocalDateTime.now()));
        if (locked == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖活动不存在或已开奖");
        }

        // Bug#17修复: 移除重复的变量声明（原代码重新声明了activity导致编译错误）
        // 所有权已在CAS之前检查，无需重复检查

        List<LotteryPrize> prizes = lotteryPrizeMapper.selectList(
                new LambdaQueryWrapper<LotteryPrize>()
                        .eq(LotteryPrize::getLotteryId, lotteryId)
                        .orderByAsc(LotteryPrize::getPrizeLevel));

        // SVC-017修复: 校验最低参与人数
        List<LotteryParticipant> participants = lotteryParticipantMapper.selectList(
                new LambdaQueryWrapper<LotteryParticipant>()
                        .eq(LotteryParticipant::getLotteryId, lotteryId));
        int minParticipants = activity.getMinParticipants() != null ? activity.getMinParticipants() : 1;
        if (participants.size() < minParticipants) {
            // 参与人数不足，回退抽奖状态
            baseMapper.update(null,
                    new LambdaUpdateWrapper<LotteryActivity>()
                            .eq(LotteryActivity::getLotteryId, lotteryId)
                            .eq(LotteryActivity::getState, 1)
                            .set(LotteryActivity::getState, 0)
                            .set(LotteryActivity::getUpdateTime, LocalDateTime.now()));
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "参与人数不足，至少需要" + minParticipants + "人参与才能开奖");
        }
        // Bug #223修复: 使用SecureRandom替代ThreadLocalRandom进行shuffle，防止抽奖结果可预测
        java.security.SecureRandom secureRandom = new java.security.SecureRandom();
        Collections.shuffle(participants, secureRandom);

        int idx = 0;
        List<Map<String, Object>> winners = new ArrayList<>();
        // P1修复: 消除 N+1 更新 — 按奖品分组后批量 UPDATE，而非逐条 updateById
        LocalDateTime winTime = LocalDateTime.now();
        for (LotteryPrize prize : prizes) {
            int winnerCount = prize.getWinnerCount() != null ? prize.getWinnerCount() : 0;
            // 收集当前奖项的中奖者 ID 列表
            List<String> winnerIds = new ArrayList<>();
            for (int i = 0; i < winnerCount && idx < participants.size(); i++, idx++) {
                LotteryParticipant p = participants.get(idx);
                winnerIds.add(p.getId());

                Map<String, Object> w = new HashMap<>();
                w.put("userId", p.getUserId());
                w.put("prizeName", prize.getPrizeName());
                w.put("prizeLevel", prize.getPrizeLevel());
                winners.add(w);
            }
            // 批量更新: 一条 SQL 更新所有中奖者
            if (!winnerIds.isEmpty()) {
                lotteryParticipantMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<LotteryParticipant>()
                                .in(LotteryParticipant::getId, winnerIds)
                                .set(LotteryParticipant::getIsWinner, 1)
                                .set(LotteryParticipant::getPrizeId, prize.getPrizeId())
                                .set(LotteryParticipant::getPrizeLevel, prize.getPrizeLevel())
                                .set(LotteryParticipant::getWinTime, winTime));
            }
        }

        // 修复: 使用LambdaUpdateWrapper只更新目标字段，避免回写整个实体覆盖CAS锁定的状态
        update(new LambdaUpdateWrapper<LotteryActivity>()
                .eq(LotteryActivity::getLotteryId, lotteryId)
                .set(LotteryActivity::getTotalWinnerCount, winners.size())
                .set(LotteryActivity::getUpdateTime, LocalDateTime.now()));

        // P0-3: 中奖通知 — 开奖在事务内，通知走 MQ 异步消费；单条失败不影响开奖结果
        notifyWinners(lotteryId, winners);

        Map<String, Object> result = new HashMap<>();
        result.put("winners", winners);
        result.put("totalWinners", winners.size());
        log.info("开奖成功: lotteryId={}, winners={}", lotteryId, winners.size());
        return result;
    }

    /**
     * P0-3: 逐个通知中奖用户（SYSTEM 类型 → Remind 落库 + WS 推送）。
     * 上限 WINNER_NOTIFY_CAP 防洪峰；通知失败仅告警。
     */
    private void notifyWinners(String lotteryId, List<Map<String, Object>> winners) {
        if (winners == null || winners.isEmpty() || messageProducer == null) {
            return;
        }
        int notified = 0;
        for (Map<String, Object> w : winners) {
            if (notified >= WINNER_NOTIFY_CAP) {
                log.warn("中奖通知超出单次上限，其余不再发送: lotteryId={}, total={}, sent={}",
                        lotteryId, winners.size(), notified);
                break;
            }
            Object userIdObj = w.get("userId");
            Object prizeNameObj = w.get("prizeName");
            if (!(userIdObj instanceof String winnerUserId)) {
                continue;
            }
            try {
                messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                        .type(com.feige.service.mq.NotificationMessage.NotificationType.SYSTEM)
                        .toUserId(winnerUserId)
                        .title("恭喜你中奖啦")
                        .content("你在抽奖活动中获得「" + (prizeNameObj != null ? prizeNameObj : "奖品") + "」，请联系发奖方领取")
                        .bizId(lotteryId)
                        .build());
                notified++;
            } catch (Exception e) {
                log.warn("中奖通知发送失败: lotteryId={}, to={}, err={}", lotteryId, winnerUserId, e.getMessage());
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> drawLottery(String lotteryId, String userId, Integer schoolId) {
        ensureTenant(getById(lotteryId), schoolId);
        return drawLottery(lotteryId, userId);
    }

    @Override
    public Map<String, Object> getLotteryByContentId(String contentId) {
        // BUG-12修复: getOne默认throwEx=true，存量重复数据命中多行时抛TooManyResultsException(接口500)
        // 改为不抛异常并LIMIT 1兜底
        LotteryActivity activity = getOne(new LambdaQueryWrapper<LotteryActivity>()
                .eq(LotteryActivity::getContentId, contentId)
                .last("LIMIT 1"), false);
        if (activity == null) throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");

        List<LotteryPrize> prizes = lotteryPrizeMapper.selectList(
                new LambdaQueryWrapper<LotteryPrize>()
                        .eq(LotteryPrize::getLotteryId, activity.getLotteryId())
                        .orderByAsc(LotteryPrize::getPrizeLevel));

        Map<String, Object> result = new HashMap<>();
        result.put("activity", activity);
        result.put("prizes", prizes);
        return result;
    }

    @Override
    public Map<String, Object> getLotteryByContentId(String contentId, Integer schoolId) {
        LotteryActivity activity = getOne(new LambdaQueryWrapper<LotteryActivity>()
                .eq(LotteryActivity::getContentId, contentId)
                .last("LIMIT 1"), false);
        ensureTenant(activity, schoolId);
        return getLotteryByContentId(contentId);
    }

    @Override
    public List<?> getPrizes(String lotteryId) {
        return lotteryPrizeMapper.selectList(
                new LambdaQueryWrapper<LotteryPrize>()
                        .eq(LotteryPrize::getLotteryId, lotteryId)
                .orderByAsc(LotteryPrize::getPrizeLevel));
    }

    @Override
    public List<?> getPrizes(String lotteryId, Integer schoolId) {
        ensureTenant(getById(lotteryId), schoolId);
        return getPrizes(lotteryId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelLottery(String lotteryId, String userId) {
        LotteryActivity activity = getById(lotteryId);
        if (activity == null) throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        if (!java.util.Objects.equals(activity.getUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权取消");
        }
        // Bug修复: 使用CAS原子UPDATE，仅允许state=0(进行中)的抽奖被取消
        // 原代码无条件UPDATE，可取消已开奖(state=1)的抽奖
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<LotteryActivity>()
                .eq(LotteryActivity::getLotteryId, lotteryId)
                .eq(LotteryActivity::getState, 0)
                .set(LotteryActivity::getState, 2)
                .set(LotteryActivity::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "抽奖活动已开奖或已取消，无法再次取消");
        }
        log.info("取消抽奖: lotteryId={}, userId={}", lotteryId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelLottery(String lotteryId, String userId, Integer schoolId) {
        ensureTenant(getById(lotteryId), schoolId);
        cancelLottery(lotteryId, userId);
    }

    @Override
    public boolean checkParticipated(String lotteryId, String userId) {
        long count = lotteryParticipantMapper.selectCount(
                new LambdaQueryWrapper<LotteryParticipant>()
                        .eq(LotteryParticipant::getLotteryId, lotteryId)
                        .eq(LotteryParticipant::getUserId, userId));
        return count > 0;
    }

    @Override
    public boolean checkParticipated(String lotteryId, String userId, Integer schoolId) {
        ensureTenant(getById(lotteryId), schoolId);
        return checkParticipated(lotteryId, userId);
    }

    private static void ensureTenant(LotteryActivity activity, Integer schoolId) {
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        }
        if (schoolId == null || schoolId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        if (activity.getSchoolId() == null || activity.getSchoolId() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "lottery has no valid school scope");
        }
        if (!Objects.equals(activity.getSchoolId(), schoolId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问其他学校的抽奖活动");
        }
    }

    // Bug#33修复: 安全的类型转换辅助方法，防止ClassCastException
    private static Integer toInt(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof String) {
            try { return Integer.parseInt((String) value); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    private static String toString(Object value) {
        return value == null ? null : value.toString();
    }
}
