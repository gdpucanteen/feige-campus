package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.PolicyChange;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AccessPolicyChangeHandler} 的消费契约测试：
 * 负载两字段（schoolId/policyVersion）→ 按 nextCursor 分页驱动内容侧重算；
 * 坏负载一律死信（VALIDATION_FAILED，重试无解的契约漂移）。
 */
class AccessPolicyChangeHandlerTest {

    private ContentApplicationService contents;
    private AccessPolicyChangeHandler handler;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        handler = new AccessPolicyChangeHandler(contents);
    }

    private DomainEventEnvelope<?> envelope(Map<String, Object> payload) {
        return EventConsumerTestSupport.envelope(EventKind.ACCESS_POLICY_CHANGED,
                PublicId.random().value(), 7L, PublicId.random(), payload);
    }

    @Test
    @DisplayName("单页收敛：previousVersion=policyVersion-1，无游标续页")
    void drivesSinglePage() {
        when(contents.handleAccessPolicyChange(7L, 2L, 3L, null, 50))
                .thenReturn(new PolicyChange(7L, 2L, 3L, 4, List.of(PublicId.random()), null, false, 1));

        String summary = handler.onAccessPolicyChanged(envelope(Map.of(
                "schoolId", 7L, "policyVersion", 3L)));

        assertThat(summary).contains("school=7").contains("v2->v3").contains("pages=1")
                .contains("reindexed=1").contains("evicted=4").contains("sharesRevoked=1")
                .doesNotContain("truncated");
    }

    @Test
    @DisplayName("多页：按 nextCursor 驱动到 hasMore=false，页间游标衔接")
    void drivesPagesUntilExhausted() {
        when(contents.handleAccessPolicyChange(9L, 0L, 1L, null, 50))
                .thenReturn(new PolicyChange(9L, 0L, 1L, 2, List.of(PublicId.random()), "cur-2", true, 0));
        when(contents.handleAccessPolicyChange(9L, 0L, 1L, "cur-2", 50))
                .thenReturn(new PolicyChange(9L, 0L, 1L, 0, List.of(), null, false, 0));

        String summary = handler.onAccessPolicyChanged(envelope(Map.of(
                "schoolId", 9L, "policyVersion", 1L)));

        assertThat(summary).contains("pages=2").contains("reindexed=1");
        verify(contents).handleAccessPolicyChange(9L, 0L, 1L, "cur-2", 50);
    }

    @Test
    @DisplayName("MAX_PAGES 兜底：抛可重试异常交还 Inbox 重投续跑（收敛标记保证重投真实推进），不无限循环")
    void truncatesRunawayPaging() {
        AccessPolicyChangeHandler bounded = new AccessPolicyChangeHandler(contents, 1);
        // 首页游标是 null：nullable 才能同时匹配 null 首页与 "next" 后续页（anyString() 不匹配 null）
        when(contents.handleAccessPolicyChange(anyLong(), anyLong(), anyLong(),
                        org.mockito.ArgumentMatchers.nullable(String.class), eq(1)))
                .thenReturn(new PolicyChange(7L, 1L, 2L, 1, List.of(PublicId.random()), "next", true, 0));

        assertThatThrownBy(() -> bounded.onAccessPolicyChanged(envelope(Map.of(
                "schoolId", 7L, "policyVersion", 2L))))
                .as("截断必须可重试（IllegalStateException 走 Inbox RETRY），此前是无人消费的 :truncated 回执")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MAX_PAGES");
        verify(contents, org.mockito.Mockito.times(AccessPolicyChangeHandler.MAX_PAGES))
                .handleAccessPolicyChange(anyLong(), anyLong(), anyLong(),
                        org.mockito.ArgumentMatchers.nullable(String.class), eq(1));
    }

    @Test
    @DisplayName("缺 policyVersion：VALIDATION_FAILED（死信），不进入重算")
    void missingPolicyVersionFails() {
        assertThatThrownBy(() -> handler.onAccessPolicyChanged(envelope(Map.of("schoolId", 7L))))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        verify(contents, never()).handleAccessPolicyChange(anyLong(), anyLong(), anyLong(), anyString(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("policyVersion < 1：死信（版本恒从 1 起，出现即生产者漂移）")
    void nonPositivePolicyVersionFails() {
        assertThatThrownBy(() -> handler.onAccessPolicyChanged(envelope(Map.of(
                "schoolId", 7L, "policyVersion", 0L))))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
