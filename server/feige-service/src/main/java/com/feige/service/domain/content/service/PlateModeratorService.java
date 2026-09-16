package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.entity.PlateModerator;
import com.feige.service.domain.content.mapper.PlateModeratorMapper;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * P2-16: 版主权限校验服务
 *
 * 版主 = Plate.userId（板块创建者）
 * 版主权限: 删除帖子、置顶/取消置顶、加精/取消加精
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlateModeratorService {

    private final PlateMapper plateMapper;
    // P2-16b: 版主任免依赖
    private final UserService userService;
    // P2-16b: 任命版主存储 — 可缺省依赖（迁移前/单测无表时降级为仅创建者判定）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PlateModeratorMapper plateModeratorMapper;

    /**
     * 检查用户是否是指定板块的版主（创建者 OR 任命版主）
     */
    public boolean isModerator(String userId, String plateId) {
        if (userId == null || plateId == null) return false;
        Plate plate = plateMapper.selectById(plateId);
        if (plate != null && userId.equals(plate.getUserId())) return true;
        // P2-16b: 任命版主命中
        return isAppointedModerator(userId, plateId);
    }

    /** 任命表命中检查 */
    private boolean isAppointedModerator(String userId, String plateId) {
        if (plateModeratorMapper == null) return false;
        try {
            return plateModeratorMapper.selectCount(new LambdaQueryWrapper<PlateModerator>()
                    .eq(PlateModerator::getPlateId, plateId)
                    .eq(PlateModerator::getUserId, userId)) > 0;
        } catch (Exception e) {
            // 表未创建等环境问题：降级为仅创建者判定
            log.debug("任命版主查询降级: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 检查用户是否有权限管理指定帖子
     * 版主可以管理其板块下的帖子
     */
    public boolean canManageContent(String userId, Content content) {
        if (userId == null || content == null) return false;
        // 管理员有全部权限（由 Spring Security 角色检查处理）
        // 版主只能管理自己板块下的帖子
        String plateId = content.getPlateId();
        if (plateId == null || plateId.isEmpty()) return false;
        return isModerator(userId, plateId);
    }

    /**
     * 检查用户是否有权限管理指定帖子（通过帖子ID查询）
     */
    public boolean canManageContent(String userId, String contentId, String plateId) {
        if (userId == null || plateId == null) return false;
        return isModerator(userId, plateId);
    }

    // ============ P2-16b: 版主任免（管理端） ============

    /**
     * 任命版主 — 校验用户存在且未被封禁，去重
     */
    public void appoint(String plateId, String userId) {
        PlateModeratorMapper mapper = requireMapper();
        Plate plate = plateMapper.selectById(plateId);
        if (plate == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "板块不存在");
        }
        User mod = userService.getPublicUserInfo(userId);
        if (mod == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "用户不存在");
        }
        if (mod.getUserState() != null && mod.getUserState() != 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "该用户已被封禁或禁言，不能任命为版主");
        }
        if (userId.equals(plate.getUserId())) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "该用户已是板块创建者（天然版主）");
        }
        if (isAppointedModerator(userId, plateId)) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "该用户已是版主");
        }
        PlateModerator record = new PlateModerator()
                .setPlateId(plateId)
                .setUserId(userId);
        record.setCreateTime(java.time.LocalDateTime.now());
        mapper.insert(record);
        log.info("任命版主: plateId={}, userId={}", plateId, userId);
    }

    /**
     * 移除任命版主
     */
    public void removeModerator(String plateId, String userId) {
        PlateModeratorMapper mapper = requireMapper();
        int deleted = mapper.delete(new LambdaQueryWrapper<PlateModerator>()
                .eq(PlateModerator::getPlateId, plateId)
                .eq(PlateModerator::getUserId, userId));
        if (deleted == 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "该用户不是任命版主");
        }
        log.info("移除版主: plateId={}, userId={}", plateId, userId);
    }

    /**
     * 版主列表（含创建者标记与公开资料）
     */
    public java.util.List<java.util.Map<String, Object>> listModerators(String plateId) {
        Plate plate = plateMapper.selectById(plateId);
        if (plate == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "板块不存在");
        }
        java.util.List<java.util.Map<String, Object>> result = new java.util.ArrayList<>();
        // 创建者（天然版主）
        User creator = findPublicUser(plate.getUserId());
        if (creator != null) {
            result.add(moderatorRow(creator, true, null));
        }
        // 任命版主
        PlateModeratorMapper mapper = requireMapper();
        if (mapper != null) {
            java.util.List<PlateModerator> appointed = mapper.selectList(
                    new LambdaQueryWrapper<PlateModerator>()
                            .eq(PlateModerator::getPlateId, plateId)
                            .orderByAsc(PlateModerator::getCreateTime));
            for (PlateModerator pm : appointed) {
                User u = findPublicUser(pm.getUserId());
                if (u != null) {
                    result.add(moderatorRow(u, false, pm.getCreateTime()));
                }
            }
        }
        return result;
    }

    private User findPublicUser(String userId) {
        try {
            return userService.getPublicUserInfo(userId);
        } catch (com.feige.common.exception.BusinessException e) {
            if (e.getErrorCode() == com.feige.common.result.ErrorCode.USER_NOT_FOUND
                    || e.getErrorCode() == com.feige.common.result.ErrorCode.NOT_FOUND) {
                return null;
            }
            throw e;
        }
    }

    private java.util.Map<String, Object> moderatorRow(User u, boolean isCreator, java.time.LocalDateTime appointedAt) {
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("userId", u.getUserId());
        row.put("nickName", u.getNickName());
        row.put("headimgUrl", u.getHeadimgUrl());
        row.put("isCreator", isCreator);
        row.put("appointedAt", appointedAt);
        return row;
    }

    private PlateModeratorMapper requireMapper() {
        if (plateModeratorMapper == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.SYSTEM_ERROR, "版主任免存储不可用（请先执行 V51 迁移）");
        }
        return plateModeratorMapper;
    }
}
