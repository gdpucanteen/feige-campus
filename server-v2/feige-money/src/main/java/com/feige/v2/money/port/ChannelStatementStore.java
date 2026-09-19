package com.feige.v2.money.port;

import java.util.List;
import java.util.Objects;

/**
 * 渠道账单的落库出口（写半区）：{@code IMPORT_CHANNEL_STATEMENT} 任务把渠道账单行
 * 写进本地表，对账（{@link ReconciliationPort}）只读这些本地行——账单必须可重放，
 * 差异才可复核。"该日账单是否已导入"的读取也在 {@link ReconciliationPort}，
 * 本接口刻意只有写。
 *
 * <p>幂等语义由实现方保证：同一天同一商户单号的重复导入结果一致
 * （落库键 {@code uk_statement_row (channel, statement_date, out_trade_no)}）。
 * 同键但<b>内容不同</b>的行属于"账单被渠道改写"，必须显式失败转人工，
 * 绝不允许静默覆盖——那会把真实的资金差异洗掉。
 */
public interface ChannelStatementStore {

    /**
     * 批量落库。行内至少能定位到订单号或渠道交易号（行记录自身约束）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception CONFLICT——同键行已存在但金额/状态不一致
     */
    void upsertAll(List<ReconciliationPort.ChannelStatementLine> lines);
}
