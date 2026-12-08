package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.application.AppealApplicationService;
import com.feige.v2.social.domain.Appeal;

/**
 * 内容治理申诉交付面：{@code POST /api/v2/appeals} 与 {@code GET /api/v2/appeals/mine}。
 *
 * <p><b>回归锁（2026-11-19 真实部署抓到的缺陷）</b>：{@code GET /appeals/mine} 是纯读端点，
 * 旧实现复用"命令上下文"（强制 Idempotency-Key）——真实部署匿名读 500 NPE
 * （{@code SocialCommandContext} 构造器 requireNonNull(idempotencyKey)）。修复后读端点
 * 收窄为读语义签名，本测试第一例**不带幂等键**打 GET，钉死 200；第二例钉写路径缺键 400。
 * 申诉控制器此前零测试覆盖，正是该缺陷漏网的原因。
 */
@DisplayName("社交 · 内容治理申诉")
class V2AppealControllerTest {

    private static final long TENANT_A = V2SocialEndpointHarness.TENANT_A;

    private AppealApplicationService appeals;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        appeals = mock(AppealApplicationService.class);
        mvc = V2SocialEndpointHarness.mvc(new V2AppealController(appeals, V2SocialEndpointHarness.profiles()));
    }

    private static Appeal filedAppeal() {
        return Appeal.open(PublicId.random(), TENANT_A, Appeal.TargetType.CONTENT, PublicId.random(),
                V2SocialEndpointHarness.STUDENT, "HIDDEN", "被隐藏的内容想申诉恢复", V2SocialEndpointHarness.T0);
    }

    @Test
    @DisplayName("GET /appeals/mine 不带 Idempotency-Key => 200（回归锁：读端点不得要求幂等键）")
    void mineWithoutIdempotencyKeyIsOk() throws Exception {
        when(appeals.listMine(anyLong(), any(PublicId.class), eq(null), eq(20)))
                .thenReturn(new CursorPage<>(List.of(), null, false));

        mvc.perform(get("/api/v2/appeals/mine")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.hasMore").value(false));
    }

    @Test
    @DisplayName("GET /appeals/mine：游标与 limit 透传，行投影含申诉事实（无 created 标记）")
    void minePassesCursorAndProjectsRows() throws Exception {
        when(appeals.listMine(anyLong(), any(PublicId.class), eq("cur-0"), eq(20)))
                .thenReturn(new CursorPage<>(List.of(AppealApplicationService.viewOf(filedAppeal())),
                        "cur-1", true));

        mvc.perform(get("/api/v2/appeals/mine").param("cursor", "cur-0")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].targetType").value("CONTENT"))
                .andExpect(jsonPath("$.items[0].status").value("OPEN"))
                .andExpect(jsonPath("$.items[0].created").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("cur-1"))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("POST /appeals：写路径缺 Idempotency-Key => 400（幂等语义只属于写）")
    void createWithoutIdempotencyKeyIs400() throws Exception {
        mvc.perform(post("/api/v2/appeals")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + PublicId.random().value()
                                + "\",\"reason\":\"申诉理由超过四字\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("提交申诉必须携带 Idempotency-Key 头"));
    }

    @Test
    @DisplayName("POST /appeals：201 + 视图带 created=true（首次建档）")
    void createReturnsCreatedWithFlag() throws Exception {
        when(appeals.file(any(), eq("CONTENT"), any(PublicId.class), any()))
                .thenReturn(new AppealApplicationService.Filed(filedAppeal(), true));

        mvc.perform(post("/api/v2/appeals")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + PublicId.random().value()
                                + "\",\"reason\":\"申诉理由超过四字\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.created").value(true));
    }
}
