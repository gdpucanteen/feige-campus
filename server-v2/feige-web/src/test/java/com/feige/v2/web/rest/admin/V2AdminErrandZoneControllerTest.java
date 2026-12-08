package com.feige.v2.web.rest.admin;

import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 后台校园服务区域（6.1）交付面：真服务 + 内存仓储（与 InMemoryErrandSlaStore 同一先例）——
 * 列表翻页、新建 201、同名校验 409、CAS 更新、词表外的筛选值当场 400、写操作必须带幂等键、
 * 租户谓词取自令牌。
 */
@DisplayName("后台校园服务区域：列表 / 新建 / 更新")
class V2AdminErrandZoneControllerTest {

    private static final long TENANT_A = V2AdminEndpointHarness.TENANT_A;
    private static final long TENANT_B = V2AdminEndpointHarness.TENANT_B;
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-0000000000a1");
    private static final String BODY = """
            {"campusId":"%s","name":"东区","openMinute":480,"closeMinute":1320,"serviceable":true}
            """.formatted(CAMPUS.value());

    private InMemoryErrandZoneStore store;
    private final Map<Long, PolicyRow> policyStore = new LinkedHashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        store = new InMemoryErrandZoneStore();
        ErrandCampusPolicyRepository policies = new ErrandCampusPolicyRepository() {
            @Override
            public Optional<PolicyRow> find(long tenantId) {
                return Optional.ofNullable(policyStore.get(tenantId));
            }

            @Override
            public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
                PolicyRow current = policyStore.get(next.tenantId());
                if (current == null ? expectedVersion != 0 : current.version() != expectedVersion) return false;
                policyStore.put(next.tenantId(), next);
                return true;
            }
        };
        ErrandCampusZoneService zones = new ErrandCampusZoneService(store, policies,
                TimeProvider.fixed(V2AdminEndpointHarness.T0), UnitOfWork.passthrough());
        ErrandApplicationService orders = mock(ErrandApplicationService.class);
        when(orders.countsByStates(anyLong(), anySet())).thenReturn(Map.of());
        mvc = V2AdminEndpointHarness.mvcAll(V2AdminEndpointHarness.tenants(),
                new V2AdminErrandZoneController(zones), new V2AdminErrandSchoolPolicyController(zones, orders));
    }

    @Test
    @DisplayName("GET /zones：租户谓词取自令牌，202 校的区域不出现在 101 校的列表里")
    void listIsTenantScoped() throws Exception {
        createZone(TENANT_B, "他校区域");

        mvc.perform(get("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false));

        createZone(TENANT_A, "东区");
        mvc.perform(get("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .param("campusId", CAMPUS.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("东区"))
                .andExpect(jsonPath("$.items[0].campusId").value(CAMPUS.value()))
                .andExpect(jsonPath("$.items[0].openMinute").value(480))
                .andExpect(jsonPath("$.items[0].closeMinute").value(1320))
                .andExpect(jsonPath("$.items[0].serviceable").value(true))
                .andExpect(jsonPath("$.items[0].version").value(1));
    }

    @Test
    @DisplayName("POST /zones：201 返回行；缺 Idempotency-Key 400；分钟越界 400")
    void createGuards() throws Exception {
        mvc.perform(post("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "zone-create-1")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("东区"))
                .andExpect(jsonPath("$.campusId").value(CAMPUS.value()))
                .andExpect(jsonPath("$.serviceable").value(true));

        mvc.perform(post("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "zone-create-2")
                        .contentType("application/json")
                        .content("""
                                {"campusId":"%s","name":"夜班","openMinute":1440,"closeMinute":1320}
                                """.formatted(CAMPUS.value())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 同校同名 409（服务层 UNIQUE 语义）
        mvc.perform(post("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "zone-create-3")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("PUT /zones/{id}:CAS 更新生效（serviceable 关闸后列表可见）；不存在的 id 404")
    void updateAppliesAndReportsUnknownId() throws Exception {
        String created = createZone(TENANT_A, "东区");
        String zoneId = extractId(created);

        mvc.perform(put("/api/v2/admin/errand/zones/{id}", zoneId)
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "zone-update-1")
                        .contentType("application/json")
                        .content("""
                                {"campusId":"%s","name":"东区","openMinute":1320,"closeMinute":360,
                                 "serviceable":false}
                                """.formatted(CAMPUS.value())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openMinute").value(1320))
                .andExpect(jsonPath("$.closeMinute").value(360))
                .andExpect(jsonPath("$.serviceable").value(false))
                .andExpect(jsonPath("$.version").value(2));

        mvc.perform(put("/api/v2/admin/errand/zones/{id}", PublicId.random().value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "zone-update-2")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("全部路由：未认证一律 401")
    void routesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/zones")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v2/admin/errand/zones").contentType("application/json").content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v2/admin/errand/zones/{id}", UUID.randomUUID())
                        .contentType("application/json").content(BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("本校跑腿策略端点可读取独立于平台总开关的策略")
    void campusPolicyReadIsAvailable() throws Exception {
        mvc.perform(get("/api/v2/admin/errand/policy")
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishEnabled").value(true))
                .andExpect(jsonPath("$.acceptEnabled").value(true))
                .andExpect(jsonPath("$.timeZoneId").value("UTC"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.awaitingAcceptanceCount").value(0));
    }

    @Test
    @DisplayName("时区切换必须提交本校预览摘要，保存不改区域分钟值")
    void timezoneChangeRequiresPreviewAndPreservesZoneMinutes() throws Exception {
        createZone(TENANT_A, "东区");
        String preview = mvc.perform(get("/api/v2/admin/errand/policy/timezone-preview")
                        .header("Authorization", "Bearer admin-token")
                        .param("targetTimeZoneId", "Asia/Shanghai"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zoneCount").value(1))
                .andExpect(jsonPath("$.zones[0].openMinute").value(480))
                .andReturn().getResponse().getContentAsString();
        String checksum = com.jayway.jsonpath.JsonPath.read(preview, "$.checksum");

        mvc.perform(put("/api/v2/admin/errand/policy")
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", "policy-zone-change-1")
                        .contentType("application/json")
                        .content("""
                                {"publishEnabled":true,"acceptEnabled":false,"timeZoneId":"Asia/Shanghai",
                                 "expectedVersion":0,"reason":"设置本校时区","timeZonePreviewChecksum":"%s"}
                                """.formatted(checksum)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptEnabled").value(false))
                .andExpect(jsonPath("$.timeZoneId").value("Asia/Shanghai"))
                .andExpect(jsonPath("$.version").value(1));

        mvc.perform(get("/api/v2/admin/errand/zones")
                        .header("Authorization", "Bearer admin-token")
                        .param("campusId", CAMPUS.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].openMinute").value(480))
                .andExpect(jsonPath("$.items[0].closeMinute").value(1320));
    }

    // ------------------------------------------------------------------ 夹具

    /** 直连服务建行（绕过 HTTP），返回响应形状的 JSON（供 PUT 用例解析 id）。 */
    private String createZone(long tenantId, String name) {
        // 服务层按调用方给的租户落行：这里借 controller 之外的直接构造保证两校数据都在库里
        ErrandCampusZoneService zones = new ErrandCampusZoneService(store,
                TimeProvider.fixed(V2AdminEndpointHarness.T0), UnitOfWork.passthrough());
        var row = zones.upsert(tenantId, null, CAMPUS, name, 480, 1320, true, PublicId.random());
        return """
                {"id":"%s"}""".formatted(row.id().value());
    }

    private static String extractId(String createdJson) {
        return createdJson.replace("{\"id\":\"", "").replace("\"}", "");
    }
}
