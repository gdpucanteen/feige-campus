package com.feige.service.domain.social.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.social.entity.CheckRecord;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.social.mapper.CheckRecordMapper;
import com.feige.service.domain.social.service.CheckRecordService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.WeChatContentModerationService;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class CheckRecordServiceImpl extends ServiceImpl<CheckRecordMapper, CheckRecord> implements CheckRecordService {

    private final ContentService contentService;
    private final WeChatContentModerationService moderationService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CheckRecord checkContent(String contentId, String userId, int schoolId) {
        // 获取帖子内容
        Content content = contentService.getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }

        // 创建审核记录
        CheckRecord record = new CheckRecord();
        record.setId(IdUtils.generateOrderedId());
        record.setContentId(contentId);
        record.setUserId(userId);
        record.setSchoolId(schoolId);
        record.setCheckState(0); // 待审核
        record.setBreakRuleState(0); // 默认无违规
        record.setCheckTime(LocalDateTime.now());
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());

        // 调用微信内容审核API
        try {
            String textToCheck = content.getTitle() + " " + content.getContentText();
            WeChatContentModerationService.ModerationResult result =
                    moderationService.checkText(textToCheck, content.getUserId());

            if (result.passed()) {
                record.setCheckState(1); // 审核通过
                record.setBreakRuleState(0);
                log.info("内容审核通过: contentId={}", contentId);
            } else {
                record.setCheckState(2); // 审核不通过
                record.setBreakRuleState(1); // 违规
                // 如果内容违规，将帖子状态改为待审核
                // Bug修复: 使用LambdaUpdateWrapper只更新目标字段，避免read-modify-write覆盖其他字段
                contentService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                        .eq(Content::getContentId, contentId)
                        .set(Content::getContentState, 2)
                        .set(Content::getUpdateTime, LocalDateTime.now()));
                log.warn("内容审核不通过: contentId={}, label={}, message={}",
                        contentId, result.label(), result.message());
            }
        } catch (Exception e) {
            log.error("内容审核异常，默认拦截待人工审核: contentId={}, error={}", contentId, e.getMessage());
            // 修复: fail-close — 审核异常时默认拦截（转人工），不默认通过
            record.setCheckState(0); // 待人工审核
            record.setBreakRuleState(0);
        }

        save(record);
        return record;
    }
}
