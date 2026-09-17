package com.feige.service.domain.operation.service;

import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 管理端高危操作审计记录器（审计 P1-18 修复）。
 *
 * 背景: bbs_operation_record 此前唯一写入点是用户反馈处理，封禁/强放款/强退款/
 * 结算模式切换/内容处置等资金与治理级操作只落 console log——管理后台"操作日志"页
 * 永远为空，合规审计断链。本记录器把高危操作统一落库，写失败仅告警不阻断业务
 * （与 FeedbackServiceImpl 审计同口径）。
 *
 * targetKind 约定（历史 90=反馈处理）:
 *  10=用户(封禁/解封/官方打标)  20=内容(审核/状态)  30=二手(下架/删除/仲裁裁决)
 *  40=跑腿(状态/指派/仲裁)      50=结算模式切换
 */
@Slf4j
@Component
public class AdminAuditRecorder {

    public static final int KIND_USER = 10;
    public static final int KIND_CONTENT = 20;
    public static final int KIND_SECONDHAND = 30;
    public static final int KIND_ERRAND = 40;
    public static final int KIND_SETTLEMENT_MODE = 50;

    @Autowired(required = false)
    private OperationRecordMapper operationRecordMapper;

    public void record(String operator, int schoolId, int targetKind, String targetId, String changeInfo, String note) {
        if (operationRecordMapper == null) {
            log.warn("管理操作审计不可用(OperationRecordMapper 未注入): targetKind={}, targetId={}", targetKind, targetId);
            return;
        }
        try {
            operationRecordMapper.insert(new OperationRecord()
                    .setSchoolId(schoolId)
                    .setRecordState(1)
                    .setOperator(StringUtils.hasText(operator) ? operator.trim() : "system")
                    .setTargetKind(targetKind)
                    .setTargetId(targetId)
                    .setChangeInfo(changeInfo)
                    .setNote(note)
                    .setOperateTime(LocalDateTime.now()));
        } catch (Exception e) {
            log.error("管理操作审计写入失败: targetKind={}, targetId={}, err={}", targetKind, targetId, e.getMessage(), e);
        }
    }
}
