/**
 * CAS (Compare-And-Swap) 并发安全代码模板
 * <p>
 * 适用场景: 多个请求同时修改同一行数据（如点赞数、浏览量、库存扣减、状态流转）
 * <p>
 * 核心原则: 不使用 "读取→修改→写回" 三步操作（存在竞态条件），
 * 而是使用 "条件更新" — UPDATE 语句自带 WHERE 条件保证原子性。
 *
 * <h3>三步法</h3>
 * <pre>
 * 1. SELECT 当前值（读取预期值）
 * 2. UPDATE SET 新值 WHERE id=? AND 当前值=预期值
 * 3. 判断 affected==0 则抛异常（并发失败）
 * </pre>
 *
 * <h3>PR Checklist</h3>
 * □ 并发写操作是否使用了 CAS 模式？
 * □ 是否避免了 read-then-write 竞态条件？
 * □ UPDATE 语句是否包含 WHERE 条件检查旧值？
 * □ affected==0 时是否抛出 BusinessException？
 */
public class CasTemplate {

    // ========================================================================
    // 模式 1: 状态流转 CAS（最常用）
    // 场景: 订单状态从 "待接单" → "已接单"，防止两个骑手同时接单
    // ========================================================================

    /*
    public boolean acceptOrder(String orderId, String riderId) {
        // Step 1: 读取当前状态（预期值）
        ErrandOrder order = errandOrderService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        int expectedState = order.getOrderState();

        // Step 2: 条件更新 — 只有状态未变时才更新
        int affected = errandOrderService.update(null,
            new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, expectedState)  // CAS 条件
                .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getApplicantId, riderId)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));

        // Step 3: 判断结果
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED);
        }
        return true;
    }
    */

    // ========================================================================
    // 模式 2: 原子递增（无需读取旧值）
    // 场景: 浏览量+1、点赞数+1 — 直接用 SQL 原子操作
    // ========================================================================

    /*
    public boolean incrementViewCount(String contentId) {
        int affected = contentService.update(null,
            new LambdaUpdateWrapper<Content>()
                .eq(Content::getContentId, contentId)
                .setSql("readNum = readNum + 1")
                .setSql("realReadNum = realReadNum + 1"));
        return affected > 0;
    }
    */

    // ========================================================================
    // 模式 3: 余额扣减 CAS（金融场景，必须精确）
    // 场景: 钱包余额扣减，防止超卖
    // ========================================================================

    /*
    public boolean deductBalance(String userId, BigDecimal amount) {
        // Step 1: 读取当前余额（预期值）
        UserWallet wallet = walletService.getById(userId);
        if (wallet == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        BigDecimal currentBalance = wallet.getBalance();
        if (currentBalance.compareTo(amount) < 0) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
        }
        BigDecimal newBalance = currentBalance.subtract(amount);

        // Step 2: 条件更新 — 余额未变时才扣减
        int affected = walletService.update(null,
            new LambdaUpdateWrapper<UserWallet>()
                .eq(UserWallet::getUserId, userId)
                .eq(UserWallet::getBalance, currentBalance)  // CAS 条件
                .set(UserWallet::getBalance, newBalance)
                .set(UserWallet::getUpdateTime, LocalDateTime.now()));

        // Step 3: 判断结果
        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED);
        }
        return true;
    }
    */

    // ========================================================================
    // 模式 4: 乐观锁版本号 CAS
    // 场景: 实体有 version 字段时，使用版本号代替值比较
    // ========================================================================

    /*
    public boolean updateWithVersion(Entity entity) {
        int currentVersion = entity.getVersion();
        entity.setVersion(currentVersion + 1);

        int affected = baseMapper.update(entity,
            new LambdaUpdateWrapper<Entity>()
                .eq(Entity::getId, entity.getId())
                .eq(Entity::getVersion, currentVersion)  // CAS 条件: 版本号匹配
        );

        if (affected == 0) {
            throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED);
        }
        return true;
    }
    */
}
