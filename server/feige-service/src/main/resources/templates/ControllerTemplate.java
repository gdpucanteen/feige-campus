/**
 * Controller 层模板 — 规范 Controller 职责边界
 * <p>
 * 核心规则:
 * 1. Controller 只注入 Service，不注入 Mapper
 * 2. Controller 不写业务逻辑（if/for/计算/CAS 全部在 Service）
 * 3. Controller 只负责: 接收参数 → 调用 Service → 返回结果
 * 4. 参数校验使用 @Valid + Bean Validation 注解
 * 5. 不在 Controller 中 try-catch（由 GlobalExceptionHandler 统一处理）
 *
 * <h3>PR Checklist</h3>
 * □ Controller 中是否注入了 Mapper？（不应该）
 * □ Controller 中是否有业务逻辑？（不应该）
 * □ 参数是否使用了 @Valid 校验？
 * □ 返回值是否统一使用 CommonResult？
 */
// @RestController
// @RequestMapping("/v1/example")
// @RequiredArgsConstructor
public class ControllerTemplate {

    // private final ExampleService exampleService;  // ✅ 只注入 Service

    // ❌ 错误: private final ExampleMapper exampleMapper;
    // ❌ 错误: private final OtherService otherService;  // 跨域调用应通过 Feign

    /**
     * 创建资源 — POST
     * 规则: 使用 @Valid 校验请求体，直接调用 Service，不做任何业务判断
     */
    /*
    @PostMapping
    public CommonResult<ExampleVO> create(@Valid @RequestBody ExampleCreateDTO dto) {
        ExampleVO result = exampleService.create(dto);
        return CommonResult.success(result);
    }
    */

    /**
     * 查询详情 — GET
     * 规则: 只做参数接收和结果返回，不做 if/else 判断
     */
    /*
    @GetMapping("/{id}")
    public CommonResult<ExampleVO> getById(@PathVariable String id) {
        ExampleVO result = exampleService.getById(id);
        return CommonResult.success(result);
    }
    */

    /**
     * 分页查询 — GET
     * 规则: 分页参数使用 @RequestParam，有默认值
     */
    /*
    @GetMapping
    public CommonResult<PageResult<ExampleVO>> page(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageResult<ExampleVO> result = exampleService.page(page, size);
        return CommonResult.success(result);
    }
    */

    /**
     * 更新资源 — PUT
     * 规则: 使用 @Valid 校验，路径参数和请求体分离
     */
    /*
    @PutMapping("/{id}")
    public CommonResult<ExampleVO> update(
            @PathVariable String id,
            @Valid @RequestBody ExampleUpdateDTO dto) {
        ExampleVO result = exampleService.update(id, dto);
        return CommonResult.success(result);
    }
    */

    /**
     * 删除资源 — DELETE
     * 规则: 软删除由 Service 层处理，Controller 只传递 ID
     */
    /*
    @DeleteMapping("/{id}")
    public CommonResult<Void> delete(@PathVariable String id) {
        exampleService.delete(id);
        return CommonResult.success();
    }
    */
}
