package com.feige.v2.money.application;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 资金侧只读分页的入参校验（契约 {@code Limit}：1..100）。
 *
 * <p>放在用例层而不是仓储层：仓储的 {@code pageSize} 还要服务 worker 内部扫描
 * （关单批次、账单导入按 1000 条跑，见 {@code MoneyPolicy}），把对外上限硬塞进仓储
 * 会让后台任务一起被限到 100。越界一律 400，而不是静默截断成合法值——静默截断会让
 * 客户端以为"这一页就是全部"。
 */
final class MoneyPage {

    /** 与 {@code openapi.yaml} 的 {@code components.parameters.Limit.maximum} 一致。 */
    static final int MAX_PUBLIC_PAGE_SIZE = 100;

    private MoneyPage() {
    }

    static int requireSize(int pageSize, String what) {
        if (pageSize < 1 || pageSize > MAX_PUBLIC_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of(what + "分页尺寸必须落在 1~" + MAX_PUBLIC_PAGE_SIZE + "，收到 " + pageSize);
        }
        return pageSize;
    }
}
