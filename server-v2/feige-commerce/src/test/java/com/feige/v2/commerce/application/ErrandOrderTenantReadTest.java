package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 跑腿订单的租户预读：跨校请求在解密整单之前就被拒绝。 */
@DisplayName("跑腿订单：先判租户再解密")
class ErrandOrderTenantReadTest {

    private final ErrandOrderRepository repository = mock(ErrandOrderRepository.class, CALLS_REAL_METHODS);

    @Test
    @DisplayName("跨校读：只查 tenant_id，绝不调用 findById（不触发 PII 解密）")
    void crossTenantReadNeverDecryptsOrder() {
        PublicId orderId = PublicId.random();
        when(repository.findTenantId(orderId)).thenReturn(Optional.of(2L));

        assertThatThrownBy(() -> repository.findByIdInTenant(orderId, 1L))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH));

        verify(repository, never()).findById(orderId);
    }

    @Test
    @DisplayName("同校读：预读通过后才解密整单")
    void sameTenantReadDecryptsAfterCheck() {
        PublicId orderId = PublicId.random();
        when(repository.findTenantId(orderId)).thenReturn(Optional.of(1L));
        when(repository.findById(orderId)).thenReturn(Optional.empty());

        assertThat(repository.findByIdInTenant(orderId, 1L)).isEmpty();
        verify(repository).findById(orderId);
    }

    @Test
    @DisplayName("订单不存在：第一跳就返回空，不解密")
    void missingOrderStopsAtPreRead() {
        PublicId orderId = PublicId.random();
        when(repository.findTenantId(orderId)).thenReturn(Optional.empty());

        assertThat(repository.findByIdInTenant(orderId, 1L)).isEmpty();
        verify(repository, never()).findById(orderId);
    }
}
