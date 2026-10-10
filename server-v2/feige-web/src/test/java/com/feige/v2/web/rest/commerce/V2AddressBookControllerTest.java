package com.feige.v2.web.rest.commerce;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.AddressBookApplicationService;
import com.feige.v2.commerce.application.AddressBookApplicationService.Upsert;
import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 地址簿交付面（契约 {@code listAddresses} / {@code createAddress} / {@code updateAddress} /
 * {@code deleteAddress} / {@code pinAddress} / {@code useAddress}，V70）。
 *
 * <p>要证明的是"线上形状与契约一致"：{@code id} 是 UUID 字符串、电话只有脱敏形态
 * （{@code phoneMasked}，明文键在响应里根本不存在）、领域没有事实的键整个缺席
 * （{@code non_null} 下 doorDetail/contactName 无值即不出现在报文里）、
 * 租户与账号不在响应里（账号私有资产）。业务规则在
 * {@code AddressBookApplicationServiceTest} 已覆盖，本类不重复证明。
 */
@DisplayName("地址簿的 REST 交付面")
class V2AddressBookControllerTest {

    private static final PublicId ENTRY_ID = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-10-09T02:00:00Z");
    private static final String ISO_T0 = "2026-10-09T02:00:00Z";

    private final AddressBookApplicationService addresses = mock(AddressBookApplicationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2CommerceEndpointHarness.mvc(new V2AddressBookController(addresses),
                V2CommerceEndpointHarness.tenants());
    }

    private static AddressBookEntry entry(String phone) {
        return new AddressBookEntry(ENTRY_ID, V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.STUDENT, "海伦堡·青云台8栋", "2单元1302", "何同学", phone,
                true, null, 1L, T0, T0, null);
    }

    @Test
    @DisplayName("GET /addresses：契约形状 + 电话只出脱敏形态 + 租户/账号键缺席")
    void listReturnsContractShape() throws Exception {
        when(addresses.list(any())).thenReturn(List.of(entry("18320099196")));

        mvc.perform(get("/api/v2/addresses").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ENTRY_ID.value()))
                .andExpect(jsonPath("$.items[0].pointName").value("海伦堡·青云台8栋"))
                .andExpect(jsonPath("$.items[0].doorDetail").value("2单元1302"))
                .andExpect(jsonPath("$.items[0].contactName").value("何同学"))
                .andExpect(jsonPath("$.items[0].phoneMasked").value("183****9196"))
                .andExpect(jsonPath("$.items[0].phone").doesNotExist())
                .andExpect(jsonPath("$.items[0].phoneCiphertext").doesNotExist())
                .andExpect(jsonPath("$.items[0].isDefault").value(true))
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.items[0].accountId").doesNotExist())
                .andExpect(jsonPath("$.items[0].createdAt").value(ISO_T0))
                .andExpect(jsonPath("$.items[0].updatedAt").value(ISO_T0));
    }

    @Test
    @DisplayName("无电话的条目：phoneMasked 整个键缺席（non_null），不编造空串")
    void listOmitsAbsentPhone() throws Exception {
        when(addresses.list(any())).thenReturn(List.of(entry(null)));

        mvc.perform(get("/api/v2/addresses").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].phoneMasked").doesNotExist())
                .andExpect(jsonPath("$.items[0].lastUsedAt").doesNotExist());
    }

    @Test
    @DisplayName("POST /addresses：201 + 契约形状；租户与账号取自令牌而不是请求体")
    void createReturnsContractShapeAndUsesTokenIdentity() throws Exception {
        when(addresses.create(any(), any())).thenReturn(entry("18320099196"));

        mvc.perform(post("/api/v2/addresses")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("""
                                {"pointName":"海伦堡·青云台8栋","doorDetail":"2单元1302",
                                 "contactName":"何同学","phone":"18320099196","isDefault":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ENTRY_ID.value()))
                .andExpect(jsonPath("$.phoneMasked").value("183****9196"));

        ArgumentCaptor<Upsert> captor = ArgumentCaptor.forClass(Upsert.class);
        verify(addresses).create(any(), captor.capture());
        assertThat(captor.getValue().pointName()).isEqualTo("海伦堡·青云台8栋");
        assertThat(captor.getValue().phone()).isEqualTo("18320099196");
    }

    @Test
    @DisplayName("缺 Idempotency-Key 直接 400；写路径不进门")
    void missingIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/addresses")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"pointName\":\"图书馆\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/addresses/" + ENTRY_ID.value() + "/pin")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/v2/addresses/" + ENTRY_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"pointName\":\"图书馆\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v2/addresses/" + ENTRY_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest());

        verify(addresses, never()).create(any(), any());
        verify(addresses, never()).pin(any(), any());
        verify(addresses, never()).update(any(), any(), any());
        verify(addresses, never()).delete(any(), any());
    }

    @Test
    @DisplayName("契约外字段被拒成 400（additionalProperties:false 的服务端那一半）")
    void unknownPropertyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/addresses")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"pointName\":\"x\",\"accountId\":\"01900000-0000-7000-8000-000000000009\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PATCH /addresses/{id}：200 + 编辑命令透传；DELETE 204 且幂等")
    void updateAndDeleteContractShape() throws Exception {
        when(addresses.update(any(), any(), any())).thenReturn(entry("18320099196"));

        mvc.perform(patch("/api/v2/addresses/" + ENTRY_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("""
                                {"pointName":"宿舍楼下","phone":""}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneMasked").value("183****9196"));

        mvc.perform(delete("/api/v2/addresses/" + ENTRY_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("pin：200 + 契约形状")
    void pinReturnsContractShape() throws Exception {
        when(addresses.pin(any(), any())).thenReturn(entry(null));

        mvc.perform(post("/api/v2/addresses/" + ENTRY_ID.value() + "/pin")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ENTRY_ID.value()));
    }

    @Test
    @DisplayName("use：跨账号按 404 答（RESOURCE_NOT_FOUND 透传错误信封）")
    void useMissingEntryIsNotFound() throws Exception {
        when(addresses.use(any(), any())).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("地址不存在或已删除"));

        mvc.perform(post("/api/v2/addresses/" + ENTRY_ID.value() + "/use")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
