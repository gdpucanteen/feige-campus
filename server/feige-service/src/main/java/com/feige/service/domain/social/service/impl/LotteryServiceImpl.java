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

    /** V41: 领奖核销码随机源 — SecureRandom 防可预测（6位数字码，含前导0），对齐 V37 活动核销码 */
    private static final java.security.SecureRandom VERIFY_CODE_RANDOM = new java.security.SecureRandom();

    /** V41: 核销码抽奖内查重重试次数；并发撞码由 V39 唯一索引拦截 + 换码重试兜底 */
    private static final int VERIFY_CODE_GEN_RETRIES = 5;

    /** V41: 自动开奖单轮扫描上限（每分钟一轮，LIMIT 防积压首轮全量拉取） */
    private static final int AUTO_DRAW_BATCH_LIMIT = 100;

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
        // V41: 开奖核心抽取为 doDrawLottery，手动开奖与定时自动开奖共用
        return doDrawLottery(activity);
    }

    /**
     * V41: 可复用开奖核心（手动开奖/定时自动开奖共用）。调用方需已完成权限校验。
     * 流程: CAS 原子抢锁(state=0→1, 回写drawTime) → 最低人数校验(不足回退state，既有语义)
     *   → SecureRandom 摇号 + 批量更新中奖标记 → 逐个中奖者签发领奖核销码(V41)
     *   → 回写 totalWinnerCount → 中奖通知(既有 remind 管线)。
     * 注意: 本方法内部自调用不经过事务代理，事务边界由公开入口方法
     *   （drawLottery / autoDrawDueLotteries）的 @Transactional 提供。
     */
    private Map<String, Object> doDrawLottery(LotteryActivity activity) {
        String lotteryId = activity.getLotteryId();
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
            // 参与人数不足，回退抽奖状态（既有语义: 手动/自动均不开奖，活动回到进行中）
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
        Collections.shuffle(participants, VERIFY_CODE_RANDOM);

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
                w.put("recordId", p.getId());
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

        // V41: 逐个中奖者签发领奖核销码（开奖时生成；码按抽奖内去重，写入 winners 供通知携带）
        for (Map<String, Object> w : winners) {
            Object recordIdObj = w.get("recordId");
            if (!(recordIdObj instanceof String recordId)) {
                continue;
            }
            String code = writeVerifyCodeWithRetry(lotteryId, recordId, false);
            w.put("verifyCode", code);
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
     * V41: 自动开奖（定时任务入口）— 扫描"截止时间已到且未开奖"的抽奖逐个执行开奖。
     * 整批一个事务（LIMIT 100 有界）：单个抽奖业务性失败（人数不足/已被并发开奖等，
     * doDrawLottery 内要么未抢锁、要么已显式回退 state=0）跳过不影响其余；
     * 系统性异常（死锁/连接中断等 RuntimeException）不捕获、直接上抛使整批事务
     * 回滚——否则 CAS 已抢锁的半开奖状态（state=1 无中奖记录/核销码）会被提交，
     * 活动永久卡死"已开奖"。整批回滚后由下一轮定时任务重试（CAS 抢锁保证幂等）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int autoDrawDueLotteries() {
        // deadline = 参与截止时间，即自动开奖触发时间（未设置 deadline 的抽奖仅手动开奖）
        List<LotteryActivity> dueList = list(new LambdaQueryWrapper<LotteryActivity>()
                .eq(LotteryActivity::getState, 0)
                .isNotNull(LotteryActivity::getDeadline)
                .le(LotteryActivity::getDeadline, LocalDateTime.now())
                .orderByAsc(LotteryActivity::getDeadline)
                .last("LIMIT " + AUTO_DRAW_BATCH_LIMIT));
        int drawn = 0;
        int skipped = 0;
        for (LotteryActivity activity : dueList) {
            try {
                // 重读最新状态，缩小扫描集与实际开奖间的竞态窗口（CAS 兜底幂等）
                LotteryActivity fresh = getById(activity.getLotteryId());
                if (fresh == null) {
                    continue;
                }
                doDrawLottery(fresh);
                drawn++;
            } catch (BusinessException e) {
                // 既有语义: 人数不足已回退 state=0，保留创建者手动开奖/取消入口；下轮不再重复告警刷屏
                skipped++;
                log.info("自动开奖跳过: lotteryId={}, reason={}", activity.getLotteryId(), e.getMessage());
            }
            // 非 BusinessException 的系统性异常不再吞: 直接上抛 → 整批 @Transactional 回滚
            // （自调用不经过代理也不会置 rollback-only，吞掉后照常提交正是危害所在），
            // 下一轮扫描重试。
        }
        if (drawn > 0 || skipped > 0) {
            log.info("自动开奖定时扫描完成: due={}, drawn={}, skipped={}", dueList.size(), drawn, skipped);
        }
        return drawn;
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
                Object codeObj = w.get("verifyCode");
                String codeSuffix = codeObj instanceof String code && !code.isEmpty()
                        ? "，领奖核销码 " + code
                        : "";
                messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                        .type(com.feige.service.mq.NotificationMessage.NotificationType.SYSTEM)
                        .toUserId(winnerUserId)
                        .title("恭喜你中奖啦")
                        .content("你在抽奖活动中获得「" + (prizeNameObj != null ? prizeNameObj : "奖品") + "」"
                                + codeSuffix + "，请到抽奖页出示核销码领取奖品")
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

    // ==================== V41: 领奖核销 ====================

    @Override
    public Map<String, Object> getMyResult(String lotteryId, String userId, Integer schoolId) {
        LotteryActivity activity = getById(lotteryId);
        ensureTenant(activity, schoolId);

        Map<String, Object> result = new HashMap<>();
        result.put("lotteryId", lotteryId);
        result.put("activityState", activity.getState());
        result.put("drawTime", activity.getDrawTime());
        result.put("deadline", activity.getDeadline());
        result.put("totalWinnerCount", activity.getTotalWinnerCount());
        // V41: 创建者标记 — 前端据此展示核销入口
        result.put("isCreator", Objects.equals(activity.getUserId(), userId));

        LotteryParticipant record = lotteryParticipantMapper.selectOne(
                new LambdaQueryWrapper<LotteryParticipant>()
                        .eq(LotteryParticipant::getLotteryId, lotteryId)
                        .eq(LotteryParticipant::getUserId, userId)
                        .last("LIMIT 1"));
        if (record == null) {
            result.put("participated", false);
            result.put("isWinner", false);
            return result;
        }
        result.put("participated", true);
        boolean winner = record.getIsWinner() != null && record.getIsWinner() == 1;
        result.put("isWinner", winner);
        if (!winner) {
            return result;
        }
        result.put("recordId", record.getId());
        result.put("prizeLevel", record.getPrizeLevel());
        result.put("prizeClaimed", record.getPrizeClaimed());
        result.put("claimedTime", record.getClaimedTime());
        result.put("winTime", record.getWinTime());
        if (record.getPrizeId() != null) {
            LotteryPrize prize = lotteryPrizeMapper.selectById(record.getPrizeId());
            result.put("prizeName", prize != null ? prize.getPrizeName() : null);
        }
        // 存量兜底: V41 前开奖的中奖记录无核销码，本人查询时懒生成回写（对齐 V37 getMySignUp 模式）
        String verifyCode = record.getVerifyCode();
        if (!StringUtils.hasText(verifyCode)) {
            // onlyWhenAbsent=CAS: 仅对仍无码的行写入，防覆盖并发下他人已写码
            String written = writeVerifyCodeWithRetry(lotteryId, record.getId(), true);
            if (written != null) {
                verifyCode = written;
            } else {
                // 并发下他人已写入 — 重读最新值，避免返回脏 null
                record = lotteryParticipantMapper.selectById(record.getId());
                verifyCode = record != null ? record.getVerifyCode() : null;
            }
        }
        result.put("verifyCode", verifyCode);
        return result;
    }

    @Override
    public List<?> getWinners(String lotteryId, String operatorUserId, Integer schoolId) {
        LotteryActivity activity = getById(lotteryId);
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        }
        boolean isAdmin = com.feige.common.security.SecurityUtils.isAdmin();
        if (!Objects.equals(activity.getUserId(), operatorUserId) && !isAdmin) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅创建者可查看中奖名单");
        }
        if (!isAdmin) {
            ensureTenant(activity, schoolId);
        }
        List<LotteryParticipant> winners = lotteryParticipantMapper.selectList(
                new LambdaQueryWrapper<LotteryParticipant>()
                        .eq(LotteryParticipant::getLotteryId, lotteryId)
                        .eq(LotteryParticipant::getIsWinner, 1)
                        .orderByAsc(LotteryParticipant::getPrizeLevel)
                        .orderByAsc(LotteryParticipant::getWinTime));
        // 奖品名一次性映射，避免 N+1
        Map<String, String> prizeNames = new HashMap<>();
        for (LotteryPrize p : lotteryPrizeMapper.selectList(
                new LambdaQueryWrapper<LotteryPrize>().eq(LotteryPrize::getLotteryId, lotteryId))) {
            prizeNames.put(p.getPrizeId(), p.getPrizeName());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (LotteryParticipant w : winners) {
            Map<String, Object> item = new HashMap<>();
            item.put("recordId", w.getId());
            item.put("userId", w.getUserId());
            item.put("prizeId", w.getPrizeId());
            item.put("prizeName", prizeNames.get(w.getPrizeId()));
            item.put("prizeLevel", w.getPrizeLevel());
            item.put("prizeClaimed", w.getPrizeClaimed());
            item.put("claimedTime", w.getClaimedTime());
            // 核销码不回传名单接口 — 只允许中奖者本人出示，核销时按码比对
            result.add(item);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> verifyPrizeByCode(String recordId, String code, String operatorUserId) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "核销码不能为空");
        }
        String normalized = code.trim();
        if (!normalized.matches("\\d{6}")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "核销码格式错误，应为6位数字");
        }
        LotteryParticipant record = lotteryParticipantMapper.selectById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "中奖记录不存在");
        }
        if (record.getIsWinner() == null || record.getIsWinner() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该记录不是中奖记录，无法核销");
        }
        LotteryActivity activity = getById(record.getLotteryId());
        if (activity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "抽奖活动不存在");
        }
        // 权限 = 抽奖创建者本人或管理员（对齐 V37 活动核销口径）
        boolean isAdmin = com.feige.common.security.SecurityUtils.isAdmin();
        if (!Objects.equals(activity.getUserId(), operatorUserId) && !isAdmin) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅发奖方可核销奖品");
        }
        // 按码核销: 记录已签发核销码时必须精确匹配（存量无码记录需中奖者先在抽奖页查看触发懒生成）
        if (!StringUtils.hasText(record.getVerifyCode())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该中奖记录暂无核销码，请中奖者先在抽奖页查看核销码");
        }
        if (!normalized.equals(record.getVerifyCode())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "核销码不正确，请核对中奖者出示的核销码");
        }
        // CAS 核销: 仅 is_winner=1 且未领取(NULL/0)可置为已领取并回写核销时间，防并发重复核销
        // （prize_claimed 兼容存量 NULL 行：语义等价未领取）
        LocalDateTime claimedTime = LocalDateTime.now();
        int affected = lotteryParticipantMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<LotteryParticipant>()
                        .eq(LotteryParticipant::getId, recordId)
                        .eq(LotteryParticipant::getIsWinner, 1)
                        .and(w -> w.eq(LotteryParticipant::getPrizeClaimed, 0)
                                .or().isNull(LotteryParticipant::getPrizeClaimed))
                        .set(LotteryParticipant::getPrizeClaimed, 1)
                        .set(LotteryParticipant::getClaimedTime, claimedTime));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "该奖品已核销，请勿重复核销");
        }
        log.info("抽奖奖品核销成功: recordId={}, lotteryId={}, operator={}", recordId, activity.getLotteryId(), operatorUserId);
        Map<String, Object> result = new HashMap<>();
        result.put("recordId", recordId);
        result.put("lotteryId", activity.getLotteryId());
        result.put("lotteryTitle", activity.getTitle());
        result.put("userId", record.getUserId());
        result.put("prizeClaimed", 1);
        result.put("claimedTime", claimedTime);
        return result;
    }

    /**
     * V41: 生成抽奖内不重复的6位数字领奖核销码（SecureRandom）
     * 全局唯一性无必要（按 lotteryId+userId 隔离），仅做抽奖内查重重试；
     * 极端并发撞码由 uk_lottery_participant_verify_code(lottery_id, verify_code)
     * 唯一索引（V39 迁移）拦截，写入方 {@link #writeVerifyCodeWithRetry} 换码重试
     */
    private String generateLotteryUniqueCode(String lotteryId) {
        String candidate = null;
        for (int i = 0; i < VERIFY_CODE_GEN_RETRIES; i++) {
            candidate = String.format("%06d", VERIFY_CODE_RANDOM.nextInt(1_000_000));
            if (lotteryParticipantMapper.selectCount(new LambdaQueryWrapper<LotteryParticipant>()
                    .eq(LotteryParticipant::getLotteryId, lotteryId)
                    .eq(LotteryParticipant::getVerifyCode, candidate)) == 0) {
                return candidate;
            }
        }
        log.warn("领奖核销码抽奖内去重重试耗尽，使用最后一次候选: lotteryId={}", lotteryId);
        return candidate;
    }

    /**
     * V39加固: 核销码写入 — 与 uk_lottery_participant_verify_code(lottery_id, verify_code)
     * 唯一索引协同: 两阶段设计下"查重通过"与"写入提交"之间仍可能被并发抢占，
     * 唯一索引在 DB 侧兜底拦截（DuplicateKey），此处换码重试（有界）。
     *
     * @param onlyWhenAbsent true=仅对存量无码行写入（懒生成 CAS，防覆盖他人已写码）
     * @return 实际写入的码；update 影响 0 行（如 onlyWhenAbsent 下他人已写入）返回 null
     * @throws IllegalStateException 有界重试耗尽仍撞码（极端并发）——系统性异常上抛，
     *               由调用方事务整体回滚（自动开奖整批回滚待下轮重试 / 请求失败重试）
     */
    private String writeVerifyCodeWithRetry(String lotteryId, String recordId, boolean onlyWhenAbsent) {
        for (int i = 0; i < VERIFY_CODE_GEN_RETRIES; i++) {
            String candidate = generateLotteryUniqueCode(lotteryId);
            com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<LotteryParticipant> wrapper =
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<LotteryParticipant>()
                            .eq(LotteryParticipant::getId, recordId)
                            .set(LotteryParticipant::getVerifyCode, candidate);
            if (onlyWhenAbsent) {
                wrapper.isNull(LotteryParticipant::getVerifyCode);
            }
            try {
                return lotteryParticipantMapper.update(null, wrapper) > 0 ? candidate : null;
            } catch (org.springframework.dao.DuplicateKeyException e) {
                log.info("领奖核销码并发撞码（唯一索引拦截），换码重试: lotteryId={}, recordId={}, attempt={}",
                        lotteryId, recordId, i + 1);
            }
        }
        throw new IllegalStateException("领奖核销码换码重试耗尽: lotteryId=" + lotteryId + ", recordId=" + recordId);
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
