package com.feige.v2.web.rest.money;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 对账结果交付面（契约 {@code GET /api/v2/reconciliation/runs/{date}}）。
 *
 * <p><b>本路由没有诚实实现，一律 503</b>。它要的是"某个业务日的对账批次聚合结果"
 * （{@code ReconciliationRun}：{@code checkedCount} / {@code differenceCount} /
 * {@code channelTotalAmountMinor} / {@code localTotalAmountMinor} / 差异明细 topN），
 * 而 V2 资金域里的对账是<b>按单笔支付订单现算的即席动作</b>，两侧对不上：
 * <ul>
 *   <li>{@code ReconciliationApplicationService#reconcilePaymentOrder} 只接受一个
 *       {@code paymentOrderId}，跑完返回一份 {@code ReconciliationReport}，<b>不落库</b>；
 *       批次结论只以审计动作 {@code RECONCILIATION_RUN} 与补偿工单的形式留下痕迹；</li>
 *   <li>没有任何"按业务日枚举当日订单"的读出口：{@code PaymentOrderRepository} 只有按 ID、
 *       按用户、按渠道交易号的查询，以及超时关单用的 {@code findExpiredPayable(now, limit)}
 *       （按到期时刻的截止扫描，不是按业务日的区间枚举）；</li>
 *   <li>因此"当日跑了多少单、渠道合计多少、本地合计多少、差异多少条"这几个必填字段
 *       <b>一个都算不出来</b>。用 0 或"当日订单为空"敷衍一份报告，就是把"没跑过对账"伪装成
 *       "对平了账"——这在资金面上是最坏的错误。</li>
 * </ul>
 *
 * <p><b>要落地这条路由需要</b>：一张持久化的对账批次表（业务日 + 渠道 + 状态 + 两侧合计 + 差异计数，
 * 由跑批任务写入，差异明细挂工单外键），以及它的按 (业务日, 渠道) 读用例。迁移与表由 database
 * owner 负责，本类不擅自建表也不伪造聚合。
 *
 * <p><b>另一处未装配</b>：契约的 {@code x-roles} 是
 * {@code SCHOOL_ADMIN}/{@code PLATFORM_ADMIN}/{@code FINANCE_OPERATOR}，而管理端角色闸门
 * （{@code V2AdminRequests}）是 {@code rest.admin} 的包内可见工具，{@code rest.money} 够不着。
 * 本类因此只做到"已认证 + 租户取自 token"。当前没有数据泄露（处理器在任何读取之前就 503），
 * 但<b>实现该读用例时必须同时补上角色门禁</b>，否则任何学生都能读到跨校的渠道对账合计。
 *
 * <p>参数校验仍然如实执行：非法业务日期 400（契约 {@code date} 是 {@code YYYY-MM-DD}），
 * 缺登录态 401，能力缺口的 503 不允许变成匿名请求的探测面。
 */
@RestController
@RequestMapping("/api/v2/reconciliation")
public class V2ReconciliationController {

    /**
     * 不注入 {@code ReconciliationApplicationService}：它唯一的入口是按订单号即席对账，
     * 本路由要的是按业务日的批次聚合，两者之间缺的是"持久化批次 + 按日枚举订单"两件事实。
     * 留一个用不上的依赖只会让下一个读代码的人以为这条路已经通了。
     *
     * <p>指定业务日的渠道对账结果（契约 {@code getReconciliationRun}）。
     *
     * <p>{@code channel} 与 {@code topN} 是可选参数：{@code topN} 越界（契约 1~200）按 400 拒绝，
     * 因为它本来就该在参数层挡掉；{@code channel} 参与绑定但用不上——缺的是"当日批次"本身，
     * 不是筛选条件。
     */
    @GetMapping("/runs/{date}")
    public void getReconciliationRun(@PathVariable String date,
                                     @RequestParam(required = false) String channel,
                                     @RequestParam(required = false) Integer topN,
                                     HttpServletRequest request) {
        // 认证前置 + 参数形状校验，都排在能力缺口判定之前。
        V2Requests.tenant(request);
        requireBusinessDate(date);
        requireTopNInRange(topN);
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("业务日对账批次未装配：对账目前是按单笔订单现算的即席动作，"
                + "既没有持久化的批次结果，也没有按业务日枚举订单的读出口（详见类注释）");
    }

    // ------------------------------------------------------------------ 私有

    /** 契约 {@code RunDatePath}：{@code ^[0-9]{4}-[0-9]{2}-[0-9]{2}$}，且必须是真实存在的日期。 */
    private static void requireBusinessDate(String raw) {
        try {
            LocalDate.parse(raw);
        } catch (DateTimeParseException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("date 必须是 YYYY-MM-DD 业务日", ex);
        }
    }

    private static void requireTopNInRange(Integer topN) {
        if (topN != null && (topN < 1 || topN > 200)) {
            throw ErrorCode.VALIDATION_FAILED.of("topN 必须落在 1~200，收到 " + topN);
        }
    }
}
