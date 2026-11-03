package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.identity.port.AccountAnonymizationPort;
import com.feige.v2.identity.port.AccountAnonymizationPort.DueAccount;
import com.feige.v2.identity.port.AuditTrailPort;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 注销账号匿名化循环（CP-03 的执行者）的行为断言：批内逐账号推进、轮数上限、
 * 单账号失败不拖垮整批且落跳过表、0 行推进（幂等/并发）不记失败、二跑零变化。
 */
@DisplayName("注销账号保留期匿名化作业")
class AccountAnonymizationWorkerTest {

    private static final Instant NOW = Instant.parse("2026-11-04T08:00:00Z");

    private final AccountAnonymizationPort anonymization = mock(AccountAnonymizationPort.class);
    private final AuditTrailPort audit = mock(AuditTrailPort.class);
    private final TimeProvider time = TimeProvider.fixed(NOW);

    private static DueAccount due(long tenantId) {
        return new DueAccount(PublicId.random(), tenantId);
    }

    @Test
    @DisplayName("按批取到期账号，逐账号匿名化并留系统审计；不足一批即收工")
    void anonymizesDueAccountsInBatches() {
        DueAccount first = due(31L);
        DueAccount second = due(32L);
        when(anonymization.findDueBatch(NOW, 2)).thenReturn(List.of(first, second), List.of());
        when(anonymization.anonymize(first.accountId(), NOW)).thenReturn(true);
        when(anonymization.anonymize(second.accountId(), NOW)).thenReturn(true);

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 2, 10).runOnce(NOW);

        assertThat(anonymized).isEqualTo(2);
        verify(audit).recordSystem(eq("account-anonymization-worker"), eq(31L),
                eq("identity.account.anonymize"), eq("account"), eq(first.accountId().value()),
                anyString(), eq(NOW), isNull(), eq(AuditTrailPort.Outcome.ALLOWED));
        verify(audit).recordSystem(eq("account-anonymization-worker"), eq(32L),
                eq("identity.account.anonymize"), eq("account"), eq(second.accountId().value()),
                anyString(), eq(NOW), isNull(), eq(AuditTrailPort.Outcome.ALLOWED));
    }

    @Test
    @DisplayName("轮数受上限约束：每轮都是满批时不会无限循环，剩余账号下一 tick 继续")
    void roundsStopAtLimit() {
        DueAccount account = due(7L);
        when(anonymization.findDueBatch(NOW, 1)).thenReturn(List.of(account));
        when(anonymization.anonymize(account.accountId(), NOW)).thenReturn(true);

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 1, 3).runOnce(NOW);

        assertThat(anonymized).isEqualTo(3);
        verify(anonymization, times(3)).findDueBatch(NOW, 1);
    }

    @Test
    @DisplayName("0 行推进（已匿名化/并发副本抢先）不是失败：不计成功、不落跳过表")
    void zeroRowAdvanceIsNotAFailure() {
        DueAccount account = due(7L);
        when(anonymization.findDueBatch(NOW, 1)).thenReturn(List.of(account), List.of());
        when(anonymization.anonymize(account.accountId(), NOW)).thenReturn(false);

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 1, 10).runOnce(NOW);

        assertThat(anonymized).isZero();
        verify(anonymization, never()).markSkipped(any(), anyString(), any());
        verify(audit, never()).recordSystem(anyString(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("单账号失败不拖垮整批（try 收进单行），失败账号落 durable_job BLOCKED 跳过行")
    void singleFailureDoesNotBlockRestOfBatch() {
        DueAccount poisoned = due(7L);
        DueAccount healthy = due(8L);
        when(anonymization.findDueBatch(NOW, 2)).thenReturn(List.of(poisoned, healthy), List.of());
        when(anonymization.anonymize(poisoned.accountId(), NOW))
                .thenThrow(new IllegalStateException("AAD 不匹配"));
        when(anonymization.anonymize(healthy.accountId(), NOW)).thenReturn(true);
        when(anonymization.markSkipped(eq(poisoned.accountId()), eq("IllegalStateException: AAD 不匹配"),
                eq(NOW))).thenReturn(true);

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 2, 10).runOnce(NOW);

        assertThat(anonymized).isEqualTo(1);
        verify(anonymization).markSkipped(eq(poisoned.accountId()),
                eq("IllegalStateException: AAD 不匹配"), eq(NOW));
        verify(audit, times(1)).recordSystem(anyString(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("跳过表写入自身失败只落日志：批内其余账号与下一 tick 不受影响")
    void skipMarkFailureDoesNotAbortBatch() {
        DueAccount poisoned = due(7L);
        DueAccount healthy = due(8L);
        when(anonymization.findDueBatch(NOW, 2)).thenReturn(List.of(poisoned, healthy), List.of());
        when(anonymization.anonymize(poisoned.accountId(), NOW))
                .thenThrow(new IllegalStateException("行锁等待超时"));
        when(anonymization.anonymize(healthy.accountId(), NOW)).thenReturn(true);
        when(anonymization.markSkipped(eq(poisoned.accountId()), anyString(), eq(NOW)))
                .thenThrow(new IllegalStateException("连接中断"));

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 2, 10).runOnce(NOW);

        assertThat(anonymized).isEqualTo(1);
        verify(audit).recordSystem(eq("account-anonymization-worker"), eq(8L),
                eq("identity.account.anonymize"), eq("account"), eq(healthy.accountId().value()),
                anyString(), eq(NOW), isNull(), eq(AuditTrailPort.Outcome.ALLOWED));
    }

    @Test
    @DisplayName("审计写入失败不回滚匿名化也不中断本轮（匿名化已提交，审计缺口落 ERROR）")
    void auditFailureDoesNotAbortBatch() {
        DueAccount account = due(7L);
        when(anonymization.findDueBatch(NOW, 1)).thenReturn(List.of(account), List.of());
        when(anonymization.anonymize(account.accountId(), NOW)).thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("审计表抖动"))
                .when(audit).recordSystem(anyString(), anyLong(), anyString(), anyString(),
                        anyString(), anyString(), any(), any(), any());

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 1, 10).runOnce(NOW);

        assertThat(anonymized).isEqualTo(1);
        verify(anonymization, never()).markSkipped(any(), anyString(), any());
    }

    @Test
    @DisplayName("整页拉取失败终止本轮（无法继续扫描），已推进的计数不丢")
    void fetchFailureEndsTickWithoutAbortingEarlierWork() {
        DueAccount done = due(7L);
        when(anonymization.findDueBatch(NOW, 1)).thenReturn(List.of(done))
                .thenThrow(new IllegalStateException("库抖动"));
        when(anonymization.anonymize(done.accountId(), NOW)).thenReturn(true);

        int anonymized = new AccountAnonymizationWorker(anonymization, audit, time, 1, 10).runOnce(NOW);

        assertThat(anonymized).isEqualTo(1);
        verify(anonymization, times(2)).findDueBatch(NOW, 1);
    }

    @Test
    @DisplayName("幂等二跑：第一跑清完到期批后，第二跑扫描为空 → 零匿名化、零审计、零跳过")
    void secondRunMakesZeroChanges() {
        DueAccount account = due(7L);
        when(anonymization.findDueBatch(NOW, 5)).thenReturn(List.of(account), List.of());
        when(anonymization.anonymize(account.accountId(), NOW)).thenReturn(true);

        AccountAnonymizationWorker worker = new AccountAnonymizationWorker(anonymization, audit, time, 5, 10);
        assertThat(worker.runOnce(NOW)).isEqualTo(1);
        int second = worker.runOnce(NOW);

        assertThat(second).isZero();
        // 匿名化只发生一次；第二跑没有新的审计与跳过登记。
        verify(anonymization, times(1)).anonymize(account.accountId(), NOW);
        verify(anonymization, never()).markSkipped(any(), anyString(), any());
        verify(audit, times(1)).recordSystem(anyString(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("构造校验：批大小/轮数必须 >= 1")
    void rejectsInvalidConfiguration() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new AccountAnonymizationWorker(anonymization, audit, time, 0, 10));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new AccountAnonymizationWorker(anonymization, audit, time, 10, 0));
    }
}
