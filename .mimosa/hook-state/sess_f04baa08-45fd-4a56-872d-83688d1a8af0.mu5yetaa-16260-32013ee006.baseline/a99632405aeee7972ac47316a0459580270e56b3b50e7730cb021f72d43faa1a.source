package com.feige.service.templates;

import com.feige.common.result.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * Controller 分层模板 — 新功能开发时直接复制修改
 *
 * <h3>Controller 层核心规则</h3>
 * <ol>
 *   <li><b>只注入 Service，禁止注入 Mapper</b> — 违反此项是最高优先级 Bug</li>
 *   <li><b>不写业务逻辑</b> — if/for/计算/校验全部放 Service 层</li>
 *   <li><b>只做参数接收 + 调用 Service + 返回结果</b></li>
 *   <li><b>权限注解用 @PreAuthorize</b>，不要在 Controller 里手动判断角色</li>
 *   <li><b>限流注解用 @RateLimit</b>，写操作必须加限流</li>
 *   <li><b>请求参数用 @Valid 校验</b>，DTO 中定义约束</li>
 *   <li><b>统一返回 CommonResult</b>，不要直接返回实体或 Map</li>
 * </ol>
 *
 * <h3>命名规范</h3>
 * <ul>
 *   <li>类名：XxxController</li>
 *   <li>路径：/v1/xxx</li>
 *   <li>方法名：动词+名词（如 createUser, getUserById）</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/v1/template")
@RequiredArgsConstructor
@Tag(name = "模板管理", description = "Controller-Service 分层模板示例")
public class ControllerTemplate {

    // ✅ 正确：只注入 Service
    private final TemplateService templateService;

    // ❌ 错误：禁止注入 Mapper（违反分层原则）
    // private final TemplateMapper templateMapper;

    // ==================== 正确示例 ====================

    /**
     * 创建资源 — POST
     * Controller 只做：接收参数 → 调用 Service → 返回结果
     */
    @Operation(summary = "创建模板")
    @PostMapping
    public CommonResult<String> create(
            @Valid @RequestBody CreateRequest request,
            HttpServletRequest httpRequest
    ) {
        String userId = (String) httpRequest.getAttribute("userId");
        // ✅ 正确：业务逻辑在 Service，Controller 只传参
        String id = templateService.create(request.getName(), userId);
        return CommonResult.ok(id);
    }

    /**
     * 查询资源 — GET
     */
    @Operation(summary = "获取模板详情")
    @GetMapping("/{id}")
    public CommonResult<Object> getById(@PathVariable String id) {
        // ✅ 正确：直接返回 Service 结果
        return CommonResult.ok(templateService.getById(id));
    }

    /**
     * 更新资源 — PUT
     */
    @Operation(summary = "更新模板")
    @PutMapping("/{id}")
    public CommonResult<Void> update(
            @PathVariable String id,
            @Valid @RequestBody UpdateRequest request
    ) {
        templateService.update(id, request.getName());
        return CommonResult.ok();
    }

    /**
     * 删除资源 — DELETE
     */
    @Operation(summary = "删除模板")
    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable String id, HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        templateService.delete(id, userId);
        return CommonResult.ok();
    }

    // ==================== 错误示例（禁止这样写） ====================

    // ❌ 错误1：Controller 里写业务逻辑
    // public CommonResult<Void> badCreate(@RequestBody CreateRequest request) {
    //     if (request.getName() == null || request.getName().isEmpty()) {  // ❌ 校验应在DTO
    //         return CommonResult.fail("名称不能为空");
    //     }
    //     Template entity = new Template();
    //     entity.setName(request.getName());
    //     entity.setCreateTime(new Date());  // ❌ 字段初始化应在Service
    //     templateMapper.insert(entity);     // ❌ 禁止直注Mapper
    //     return CommonResult.ok();
    // }

    // ❌ 错误2：Controller 里做权限判断
    // public CommonResult<Void> badDelete(@PathVariable String id, HttpServletRequest request) {
    //     String userId = (String) request.getAttribute("userId");
    //     Template template = templateMapper.selectById(id);  // ❌ 禁止直注Mapper
    //     if (!template.getUserId().equals(userId)) {          // ❌ 权限判断应在Service
    //         return CommonResult.fail("无权操作");
    //     }
    //     templateMapper.deleteById(id);
    //     return CommonResult.ok();
    // }

    // ==================== DTO 定义 ====================

    /**
     * 创建请求 DTO — 参数校验在 DTO 层，不在 Controller
     */
    @lombok.Data
    public static class CreateRequest {
        @NotBlank(message = "名称不能为空")
        private String name;
    }

    /**
     * 更新请求 DTO
     */
    @lombok.Data
    public static class UpdateRequest {
        @NotBlank(message = "名称不能为空")
        private String name;
    }
}
