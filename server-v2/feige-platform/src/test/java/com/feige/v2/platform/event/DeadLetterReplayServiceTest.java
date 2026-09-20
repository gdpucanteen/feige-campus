package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DeadLetterRedrive;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.InboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DeadLetterReplayService} 编排测试（W5-4）：授权 → CAS → 重驱 → 重置/回退/确认
 * 的每一步边界，全部用 mock 端口钉住调用次序与守卫。
 */
class DeadLetterReplayServiceTest {

    private static final Instant T0 = Instant.parse("2026-09-20T02:00:00Z");
    private static final String APPROVER = "019517ef-aaaa-7abc-8def-0123456789ab";

    private DeadLetterRepository deadLetters;
    private InboxRepository inbox;
    private DeadLetterRedrive redrive;
    private DeadLetterReplayService service;

    @BeforeEach
    void setUp() {
        deadLetters = mock(DeadLetterRepository.class);
        inbox = mock(InboxRepository.class);
        redrive = mock(DeadLetterRedrive.class);
        TimeProvider time = TimeProvider.mutable(T0);
        service = new DeadLetterReplayService(deadLetters, inbox, redrive, time);
    }

    private DeadLetterEntry durableOpen() {
        // 行 id 必须与调用键一致：仓储 find(id) 返回的行经 canon() 归一（BINARY(16) 主键映射），
        // id 不同会被重建为副本，聚合变异就落不到测试持有的实例上。
        return new DeadLetterEntry("id", "INBOX", "evt-1",
                EventKind.PAYMENT_SUCCEEDED.eventType(), "group", new byte[] {1},
                "RETRY_EXHAUSTED", "boom", 5, T0, true, DeadLetterEntry.State.OPEN, 1L);
    }

    @Test
    @DisplayName("资金事件重放缺授权人：领域层直接拒绝，不产生任何 CAS 或重驱")
    void durableWithoutApproverRejectedBeforeAnything() throws Exception {
        when(deadLetters.find("id")).thenReturn(Optional.of(durableOpen()));

        assertThatThrownBy(() -> service.replay("id", null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("人工授权");
        verify(deadLetters, never()).update(any(), anyLong());
        verify(redrive, never()).requeue(anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("授权 → CAS → DLQ重驱 → Inbox重置：全链成功，行保持 REPLAYING 等消费确认")
    void happyPathRequeuesAndResetsInbox() throws Exception {
        DeadLetterEntry entry = durableOpen();
        when(deadLetters.find("id")).thenReturn(Optional.of(entry));
        when(deadLetters.update(any(), eq(1L))).thenReturn(true);
        when(redrive.requeue("feige.v2.money.dlq", "feige.v2.money.queue", "evt-1", 200)).thenReturn(1);

        DeadLetterReplayService.ReplayReceipt receipt = service.replay("id", APPROVER);

        assertThat(receipt.status()).isEqualTo(DeadLetterReplayService.Status.REQUEUED);
        verify(redrive).requeue("feige.v2.money.dlq", "feige.v2.money.queue", "evt-1", 200);
        verify(inbox).resetForReplay("evt-1", "group");
        // 行停在 REPLAYING：重放是否真正收敛由重投后的消费结果决定
        assertThat(entry.state()).isEqualTo(DeadLetterEntry.State.REPLAYING);
        assertThat(entry.replayedBy()).isEqualTo(APPROVER);
        verify(deadLetters, never()).update(any(), eq(2L));
    }

    @Test
    @DisplayName("DLQ 里找不到原件（不可重试类被 ACK，broker 无原件）：如实回退 OPEN")
    void notInDlqRevertsToOpen() throws Exception {
        DeadLetterEntry entry = durableOpen();
        when(deadLetters.find("id")).thenReturn(Optional.of(entry));
        when(deadLetters.update(any(), eq(1L))).thenReturn(true);
        when(deadLetters.update(any(), eq(2L))).thenReturn(true);
        when(redrive.requeue(anyString(), anyString(), anyString(), anyInt())).thenReturn(0);

        DeadLetterReplayService.ReplayReceipt receipt = service.replay("id", APPROVER);

        assertThat(receipt.status()).isEqualTo(DeadLetterReplayService.Status.NOT_IN_DLQ);
        assertThat(entry.state()).isEqualTo(DeadLetterEntry.State.OPEN);
        assertThat(entry.replayedBy()).isNull();
        verify(inbox, never()).resetForReplay(anyString(), anyString());
    }

    @Test
    @DisplayName("eventType 无法唯一定位队列：死信前拒绝，绝不猜目标队列")
    void ambiguousEventTypeRejected() {
        DeadLetterEntry entry = new DeadLetterEntry("id", "INBOX", "evt-x", "not-a-registered-type",
                "group", new byte[0], "RETRY_EXHAUSTED", "boom", 1, T0, false, DeadLetterEntry.State.OPEN, 1L);
        when(deadLetters.find("id")).thenReturn(Optional.of(entry));

        assertThatThrownBy(() -> service.replay("id", null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("无法唯一定位队列");
        verify(deadLetters, never()).update(any(), anyLong());
    }

    @Test
    @DisplayName("重驱抛可重试传输异常：回退 OPEN 后原样上抛")
    void transportExceptionRevertsThenRethrows() throws Exception {
        DeadLetterEntry entry = durableOpen();
        when(deadLetters.find("id")).thenReturn(Optional.of(entry));
        when(deadLetters.update(any(), eq(1L))).thenReturn(true);
        when(deadLetters.update(any(), eq(2L))).thenReturn(true);
        when(redrive.requeue(anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new EventTransport.TransportException("broker 抖动", true));

        assertThatThrownBy(() -> service.replay("id", APPROVER))
                .isInstanceOf(EventTransport.TransportException.class);
        assertThat(entry.state()).isEqualTo(DeadLetterEntry.State.OPEN);
    }

    @Test
    @DisplayName("confirmResolved：REPLAYING → RESOLVED 走 CAS")
    void confirmResolvedAdvancesState() {
        DeadLetterEntry entry = durableOpen();
        entry.requestReplay(T0.plusSeconds(1), APPROVER);
        when(deadLetters.find("id")).thenReturn(Optional.of(entry));
        when(deadLetters.update(any(), eq(2L))).thenReturn(true);

        DeadLetterEntry resolved = service.confirmResolved("id");

        assertThat(resolved.state()).isEqualTo(DeadLetterEntry.State.RESOLVED);
        verify(deadLetters).update(entry, 2L);
    }
}
