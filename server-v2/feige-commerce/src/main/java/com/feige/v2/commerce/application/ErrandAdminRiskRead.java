package com.feige.v2.commerce.application;

import com.feige.v2.commerce.port.ErrandRiskSignalRepository;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Candidate;
import com.feige.v2.commerce.port.ErrandRiskSignalRepository.Signal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 管理订单列表的风险信号投影。 */
public final class ErrandAdminRiskRead {
    private final ErrandRiskSignalRepository signals;

    public ErrandAdminRiskRead(ErrandRiskSignalRepository signals) {
        this.signals = Objects.requireNonNull(signals);
    }

    public Map<Candidate, List<Signal>> signalsFor(List<Candidate> candidates, Instant now) {
        return signals.signalsFor(candidates, now);
    }
}
