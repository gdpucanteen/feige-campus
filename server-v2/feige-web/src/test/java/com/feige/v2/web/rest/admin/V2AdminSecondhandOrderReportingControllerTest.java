package com.feige.v2.web.rest.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.SecondhandOrderReportingService;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway.Classification;
import org.junit.jupiter.api.Test;

class V2AdminSecondhandOrderReportingControllerTest {
    private static final long SCHOOL = V2AdminEndpointHarness.TENANT_A;
    private final PublicId order = PublicId.random();
    private final String path = "/api/v2/admin/orders/" + order.value() + "/reporting-classification";
    private final SecondhandOrderReportingGateway gateway = mock(SecondhandOrderReportingGateway.class);
    private final AdminAuditService audit = mock(AdminAuditService.class);
    private final AtomicBoolean inTransaction = new AtomicBoolean();
    private final UnitOfWork transaction = new UnitOfWork() {
        @Override
        public <T> T inTransaction(Supplier<T> work) {
            inTransaction.set(true);
            try {
                return work.get();
            } finally {
                inTransaction.set(false);
            }
        }
    };
    private final org.springframework.test.web.servlet.MockMvc mvc = V2AdminEndpointHarness.mvc(
            new V2AdminSecondhandOrderReportingController(new SecondhandOrderReportingService(
                    gateway, audit, transaction, TimeProvider.fixed(V2AdminEndpointHarness.T0))),
            V2AdminEndpointHarness.tenants());

    @Test
    void changesUseTrustedSchoolAndAuditWithinTheTransaction() throws Exception {
        var before = new Classification(false, 0);
        var fingerprint = new java.util.concurrent.atomic.AtomicReference<String>();
        when(gateway.claim(any(), any(), eq(SCHOOL), eq(order), any(), any())).thenAnswer(invocation -> {
            String current = invocation.getArgument(4);
            if (fingerprint.compareAndSet(null, current)) return true;
            if (fingerprint.get().equals(current)) return false;
            throw com.feige.v2.kernel.error.ErrorCode.IDEMPOTENT_KEY_REUSED.of("同键异体");
        });
        when(gateway.find(SCHOOL, order)).thenReturn(Optional.of(before));
        when(gateway.compareAndSet(SCHOOL, order, before, true)).thenAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(inTransaction.get());
            return true;
        });
        when(audit.record(any(), eq(AdminAuditService.SensitiveAction.SECONDHAND_ORDER_REPORT_CLASSIFICATION),
                eq("secondhand_order"), eq(order), eq("核对为验收用单"), isNull(),
                eq("testOrder=false"), eq("testOrder=true,version=1"), any(), any()))
                .thenAnswer(invocation -> {
                    org.junit.jupiter.api.Assertions.assertTrue(inTransaction.get());
                    return null;
                });
        var request = put(path + "?schoolId=9999").header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "test-order-01")
                        .contentType("application/json")
                        .content("{\"testOrder\":true,\"expectedVersion\":0,\"reason\":\"核对为验收用单\"}");
        for (int retry = 0; retry < 2; retry++) {
            mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.testOrder").value(true))
                    .andExpect(jsonPath("$.version").value(1))
                    .andExpect(jsonPath("$.canChange").value(true));
        }
        mvc.perform(put(path).header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "test-order-01")
                        .contentType("application/json")
                        .content("{\"testOrder\":false,\"expectedVersion\":0,\"reason\":\"纠正测试分类\"}"))
                .andExpect(status().isConflict());
        verify(gateway).compareAndSet(SCHOOL, order, before, true);
        verify(audit).record(any(), eq(AdminAuditService.SensitiveAction.SECONDHAND_ORDER_REPORT_CLASSIFICATION),
                eq("secondhand_order"), eq(order), eq("核对为验收用单"), isNull(), eq("testOrder=false"),
                eq("testOrder=true,version=1"), any(), any());
    }

    @Test
    void rejectsStudentsMissingOrdersAndStaleWrites() throws Exception {
        mvc.perform(get(path).header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(gateway, audit);
        mvc.perform(get(path).header("Authorization", "Bearer admin-token"))
                .andExpect(status().isNotFound());
        when(gateway.find(SCHOOL, order)).thenReturn(Optional.of(new Classification(true, 1)));
        when(gateway.claim(any(), any(), eq(SCHOOL), eq(order), any(), any())).thenReturn(true);
        mvc.perform(put(path).header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "test-order-02")
                        .contentType("application/json")
                        .content("{\"testOrder\":false,\"expectedVersion\":0,\"reason\":\"纠正测试分类\"}"))
                .andExpect(status().isConflict());
        verifyNoInteractions(audit);
    }
}
