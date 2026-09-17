package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * P2-8b: 用户信用分服务 — 治理护城河（Discourse 信任等级的简化实现）
 *
 * 分值区间与联动:
 * - >= 80 良好: 正常发帖
 * - 50-79 观察: 发帖先审后发（contentState=2 待审核）
 * - 20-49 受限: 同上（先审后发），并提示信用分不足
 * - < 20 禁止发帖
 *
 * 调整来源: 举报成立 -10、AI 审核驳回 -15、管理员手动调整（预留）。
 */
@Slf4j
@Service
public class UserCreditService extends ServiceImpl<UserMapper, User> {

    public static final int DEFAULT_SCORE = 80;
    public static final int MIN_SCORE = 0;
    public static final int MAX_SCORE = 120;

    /** 发帖先审后发阈值 */
    public static final int THRESHOLD_MODERATED = 50;
    /** 禁止发帖阈值 */
    public static final int THRESHOLD_BANNED = 20;

    /** 查询信用分（无记录/异常时返回默认值） */
    public int getScore(String userId) {
        if (userId == null || userId.isEmpty()) {
            return DEFAULT_SCORE;
        }
        try {
            User user = getById(userId);
            if (user != null && user.getCreditScore() != null) {
                return user.getCreditScore();
            }
        } catch (Exception e) {
            log.warn("查询信用分失败: userId={}, err={}", userId, e.getMessage());
        }
        return DEFAULT_SCORE;
    }

    /** 调整信用分（clamp 到 [0,120]），delta 可为负 */
    public void adjust(String userId, int delta, String reason) {
        if (userId == null || userId.isEmpty() || delta == 0) {
            return;
        }
        try {
            User user = getById(userId);
            if (user == null) {
                return;
            }
            int current = user.getCreditScore() != null ? user.getCreditScore() : DEFAULT_SCORE;
            int updated = Math.max(MIN_SCORE, Math.min(MAX_SCORE, current + delta));
            if (updated == current) {
                return;
            }
            User update = new User();
            update.setUserId(userId);
            update.setCreditScore(updated);
            updateById(update);
            log.info("信用分调整: userId={}, {} -> {} ({}), reason={}", userId, current, updated, delta, reason);
        } catch (Exception e) {
            log.error("信用分调整失败: userId={}, delta={}, err={}", userId, delta, e.getMessage());
        }
    }

    /**
     * 发帖处置: 0=正常, 1=先审后发, 2=禁止发帖
     */
    public int postPolicy(String userId) {
        int score = getScore(userId);
        if (score < THRESHOLD_BANNED) {
            return 2;
        }
        if (score < THRESHOLD_MODERATED) {
            return 1;
        }
        return 0;
    }
}
