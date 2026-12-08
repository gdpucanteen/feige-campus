package com.feige.v2.bootstrap.event;

import java.util.List;
import java.util.Map;

import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentCacheKeyFactory.ViewerClass;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentVerificationChangeHandlerTest {

    private ContentApplicationService contents;
    private StudentVerificationChangeHandler handler;

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        handler = new StudentVerificationChangeHandler(contents);
    }

    private DomainEventEnvelope<?> envelope(Map<String, Object> payload) {
        return EventConsumerTestSupport.envelope(EventKind.STUDENT_VERIFICATION_CHANGED,
                PublicId.random().value(), 17L, PublicId.random(), payload);
    }

    @Test
    @DisplayName("认证状态变化定向失效旧读者类别，并保留账户与学校范围")
    void invalidatesPreviousReaderClass() {
        PublicId accountId = PublicId.random();
        when(contents.invalidateForViewer(17L, accountId, ViewerClass.PENDING, List.of()))
                .thenReturn(List.of("v2:content:17:4:PENDING:detail:content"));

        String result = handler.onStudentVerificationChanged(envelope(Map.of(
                "verificationId", PublicId.random().value(),
                "accountId", accountId.value(),
                "schoolId", 17L,
                "previousStatus", "PENDING",
                "status", "VERIFIED",
                "policyVersion", 4L)));

        verify(contents).invalidateForViewer(17L, accountId, ViewerClass.PENDING, List.of());
        assertThat(result).contains("school=17").contains(accountId.value())
                .contains("previous=PENDING").contains("evicted=1");
    }

    @Test
    @DisplayName("缺少或非法的旧认证状态按契约错误处理，不静默略过缓存失效")
    void rejectsMalformedPreviousStatus() {
        assertThatThrownBy(() -> handler.onStudentVerificationChanged(envelope(Map.of(
                "accountId", PublicId.random().value(),
                "schoolId", 17L,
                "status", "VERIFIED",
                "policyVersion", 4L))))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
    }
}
