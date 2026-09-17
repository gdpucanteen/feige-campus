/**
 * Service 层模板 — 规范 Service 职责边界
 * <p>
 * 核心规则:
 * 1. Service 注入 Mapper，负责业务逻辑（校验/CAS/事务/领域事件）
 * 2. 所有并发写操作必须使用 CAS 模式（见 CasTemplate）
 * 3. 写操作方法添加 @Transactional(rollbackFor = Exception.class)
 * 4. 业务校验失败抛出 BusinessException(ErrorCode.XXX)
 * 5. Entity → VO 转换在 Service 层完成（不在 Controller 层）
 * 6. 跨服务调用通过 Feign Client（不直接注入其他域的 Service）
 *
 * <h3>PR Checklist</h3>
 * □ 写操作是否添加了 @Transactional？
 * □ 并发写是否使用了 CAS 模式？
 * □ 业务校验是否抛出 BusinessException？
 * □ 是否避免了跨域直接注入 Service？
 */
// @Service
// @RequiredArgsConstructor
public class ServiceTemplate {

    // private final ExampleMapper exampleMapper;  // ✅ 注入 Mapper
    // private final ExampleService exampleService;  // ✅ 单体架构直接注入 Service

    /**
     * 创建资源 — 包含业务校验 + 事务
     */
    /*
    @Transactional(rollbackFor = Exception.class)
    public ExampleVO create(ExampleCreateDTO dto) {
        // 1. 业务校验
        Example existing = exampleMapper.selectOne(
            new LambdaQueryWrapper<Example>()
                .eq(Example::getName, dto.getName()));
        if (existing != null) {
            throw new BusinessException(ErrorCode.CONFLICT);
        }

        // 2. 构建实体
        Example entity = new Example();
        entity.setId(IdUtils.generateOrderedId());
        entity.setName(dto.getName());
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());

        // 3. 持久化
        exampleMapper.insert(entity);

        // 4. 返回 VO
        return toVO(entity);
    }
    */

    /**
     * 更新资源 — 包含 CAS 并发控制
     */
    /*
    @Transactional(rollbackFor = Exception.class)
    public ExampleVO update(String id, ExampleUpdateDTO dto) {
        // 1. 读取当前数据（CAS 预期值）
        Example entity = exampleMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        // 2. CAS 条件更新
        int affected = exampleMapper.update(null,
            new LambdaUpdateWrapper<Example>()
                .eq(Example::getId, id)
                .eq(Example::getUpdateTime, entity.getUpdateTime())  // CAS 条件
                .set(Example::getName, dto.getName())
                .set(Example::getUpdateTime, LocalDateTime.now()));

        // 3. 并发冲突检测
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED);
        }

        // 4. 返回更新后的数据
        Example updated = exampleMapper.selectById(id);
        return toVO(updated);
    }
    */

    /**
     * Entity → VO 转换 — 在 Service 层完成
     */
    /*
    private ExampleVO toVO(Example entity) {
        ExampleVO vo = new ExampleVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }
    */
}
