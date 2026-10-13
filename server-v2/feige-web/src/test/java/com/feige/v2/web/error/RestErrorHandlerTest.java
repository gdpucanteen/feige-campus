package com.feige.v2.web.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 错误协议出口（主执行文档 Task 5 的"统一错误 envelope"一条）。
 *
 * <p>这里守的三件事，每件都对应一次真实事故形态：
 * <ul>
 *   <li>HTTP 语义必须分档到 405/415/400，不能被 {@code Exception} 兜底统一吞成 500——
 *       切换窗口的自动止损阈值看的就是 5xx 比例，把客户端错误算成服务端故障会误触发止损；</li>
 *   <li>未预期异常的回体不得带出异常消息（里面常有 SQL 片段、表名、他校主键）；</li>
 *   <li>错误体必须稳定携带 {@code code} 与 {@code traceId}，客户端分支靠 code 不靠文案。</li>
 * </ul>
 */
@DisplayName("统一错误出口 RestErrorHandler")
class RestErrorHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(new RestErrorHandler())
                .build();
    }

    @Test
    @DisplayName("方法不匹配 → 405 METHOD_NOT_ALLOWED（不是 500）")
    void methodNotAllowedIsNotSwallowed() throws Exception {
        mvc.perform(put("/v2-probe/thing"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.httpStatus").value(405));
    }

    @Test
    @DisplayName("内容类型不支持 → 415 UNSUPPORTED_MEDIA_TYPE（不是 500）")
    void unsupportedMediaTypeIsNotSwallowed() throws Exception {
        mvc.perform(post("/v2-probe/thing")
                        .contentType("text/plain")
                        .content("plain"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    @DisplayName("请求体无法绑定 → 400 VALIDATION_FAILED 且不回显原文")
    void unreadableBodyIsValidationFailed() throws Exception {
        mvc.perform(post("/v2-probe/thing")
                        .contentType("application/json")
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("请求体格式非法"));
    }

    @Test
    @DisplayName("?limit=abc 这类参数转换失败 → 400，不回显提交值也不报 500")
    void typeMismatchOnRequestParamIsValidationFailed() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("limit", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("参数 limit 不是合法取值"));
    }

    @Test
    @DisplayName("缺少必填 query 参数 → 400 VALIDATION_FAILED（论坛审查 2026-10-12 P3-2：此前落 500）")
    void missingRequiredParamIsValidationFailed() throws Exception {
        mvc.perform(get("/v2-probe/required"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("缺少必填参数 keyword"));
    }

    @Test
    @DisplayName("控制器体内裸 PublicId.parse 抛的 IllegalArgumentException → 400（此前落 500，§九 P2-10）")
    void illegalArgumentFromIdParsingIsValidationFailed() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "badId"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("请求参数格式非法"));
    }

    @Test
    @DisplayName("IAE 的回体不回显异常原文（消息可能带内部状态），排障只靠 traceId")
    void illegalArgumentNeverLeaksMessage() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "badId"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("不是合法 UUID"))))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("领域异常按 ErrorCode 自带的 HTTP 状态分档，traceId 必带")
    void domainErrorKeepsItsOwnStatus() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "tenant"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("未注册的路径 → 404 RESOURCE_NOT_FOUND，绝不贡献 5xx")
    void unmappedPathIsNotFound() throws Exception {
        // Spring Boot 3.2 起这条路径抛 NoResourceFoundException（不是 NoHandlerFoundException）。
        // 落进 500 兜底时，切换窗口的止损阈值（5xx 比例）会被"前端先上线的页面"稳定触发。
        mvc.perform(get("/api/v2/wallet"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("未预期异常只回固定文案：异常消息与堆栈一律不外泄")
    void unexpectedErrorNeverLeaksMessage() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("服务内部错误"))
                .andExpect(jsonPath("$.details").isEmpty());
    }

    @Test
    @DisplayName("可重试 409（锁/CAS 争用）带 Retry-After，客户端可带同一把键重放")
    void retryableConflictCarriesRetryAfter() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "contention"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIMISTIC_LOCK_CONFLICT"))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"));
    }

    @Test
    @DisplayName("不可重试的 409（幂等键复用）不带 Retry-After")
    void nonRetryableConflictHasNoRetryAfter() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "reused"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENT_KEY_REUSED"))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
    }

    @Test
    @DisplayName("500 即使标记 retryable 也不发 Retry-After：什么时候会好没有答案")
    void internalErrorHasNoRetryAfter() throws Exception {
        mvc.perform(get("/v2-probe/thing").param("failWith", "boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
    }

    @RestController
    static final class ProbeController {

        @GetMapping("/v2-probe/thing")
        ResponseEntity<String> read(@RequestParam(required = false) Integer limit,
                                    @RequestParam(required = false) String failWith) {
            if ("tenant".equals(failWith)) {
                throw ErrorCode.TENANT_MISMATCH.of("学校 202 不在当前管理员的可视范围内");
            }
            if ("boom".equals(failWith)) {
                // 消息里刻意放"表名 + 他校主键"，用来证明兜底不会把它带进响应体。
                throw new IllegalStateException("ledger_entry account=01a0b8c0 tenant_id=202 余额对不上");
            }
            if ("badId".equals(failWith)) {
                // 复刻 Role/Operation 控制器里裸 PublicId.parse 的形状：路径变量是 String，
                // UUID 形状校验在控制器体内做，畸形 ID 由它抛 IAE（§九 P2-10）。
                throw new IllegalArgumentException("不是合法 UUID: 018f-zz");
            }
            if ("contention".equals(failWith)) {
                // P0-3：锁/CAS 争用类失败的可重试出口——死锁重试预算耗尽时资金侧抛的就是它。
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("资金事务在数据库锁争用下重试 5 次仍未成功");
            }
            if ("reused".equals(failWith)) {
                throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用");
            }
            return ResponseEntity.ok("limit=" + limit);
        }

        @GetMapping("/v2-probe/required")
        ResponseEntity<String> required(@RequestParam String keyword) {
            return ResponseEntity.ok(keyword);
        }

        @PostMapping("/v2-probe/thing")
        ResponseEntity<String> create(@RequestBody ThingRequest body) {
            return ResponseEntity.ok(body.name());
        }

        record ThingRequest(String name) {
        }
    }

}
