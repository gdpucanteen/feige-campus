package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.PopupNoRemind;
import com.feige.service.domain.operation.mapper.PopupNoRemindMapper;
import com.feige.service.domain.operation.service.PopupNoRemindService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 弹窗"不再提醒"服务实现（operation 限界上下文）
 */
@Service
@RequiredArgsConstructor
public class PopupNoRemindServiceImpl implements PopupNoRemindService {

    private final PopupNoRemindMapper popupNoRemindMapper;

    /** 弹窗类型白名单 (Bug#84: 防止任意字符串注入) */
    private static final Set<String> ALLOWED_POPUP_TYPES = Set.of("group_join", "activity_remind", "system_notice");

    @Override
    public boolean hasNoRemind(String userId, String popupType, Long schoolId) {
        return popupNoRemindMapper.selectOne(
                new LambdaQueryWrapper<PopupNoRemind>()
                        .eq(PopupNoRemind::getUserId, userId)
                        .eq(PopupNoRemind::getPopupType, popupType)
                        .eq(PopupNoRemind::getSchoolId, schoolId)
                        .last("LIMIT 1")) != null;
    }

    @Override
    public void setNoRemind(String userId, String popupType, Long schoolId) {
        // Bug#84修复: popupType参数白名单校验，防止任意字符串注入
        if (!ALLOWED_POPUP_TYPES.contains(popupType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "无效的弹窗类型");
        }
        // 幂等: 已存在则忽略，避免重复插入
        if (hasNoRemind(userId, popupType, schoolId)) {
            return;
        }
        PopupNoRemind record = new PopupNoRemind()
                .setUserId(userId)
                .setPopupType(popupType)
                .setSchoolId(schoolId)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());
        popupNoRemindMapper.insert(record);
    }
}
