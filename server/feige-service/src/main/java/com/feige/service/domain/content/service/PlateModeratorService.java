package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.PlateMapper;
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

    /**
     * 检查用户是否是指定板块的版主
     */
    public boolean isModerator(String userId, String plateId) {
        if (userId == null || plateId == null) return false;
        Plate plate = plateMapper.selectById(plateId);
        return plate != null && userId.equals(plate.getUserId());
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
}
