package com.feige.v2.commerce.application;

import java.util.Objects;

import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.money.SettlementCommand;

/**
 * 结算投递结果：把"生成了哪条命令"与"资金上下文是否接受"一起返回，
 * 使调用方（HTTP 适配器、补偿任务）能区分首次受理与幂等重放，而不是只看一个 boolean。
 */
public record SettlementSubmission(SettlementCommand command, SettlementCommandPort.Outcome outcome) {

    public SettlementSubmission {
        command = Objects.requireNonNull(command, "command");
        outcome = Objects.requireNonNull(outcome, "outcome");
    }

    public boolean acceptedForFirstTime() {
        return outcome == SettlementCommandPort.Outcome.ACCEPTED;
    }
}
