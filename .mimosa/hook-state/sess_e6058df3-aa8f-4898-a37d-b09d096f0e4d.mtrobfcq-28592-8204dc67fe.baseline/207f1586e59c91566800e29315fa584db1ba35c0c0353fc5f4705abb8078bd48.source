package com.feige.service.templates;

/**
 * CAS (Compare-And-Swap) 并发安全代码模板
 *
 * <p>使用场景：任何涉及并发写入的场景（如库存扣减、积分变更、状态机流转、点赞计数等）
 * 必须使用 CAS 三步法，防止并发导致的数据不一致。
 *
 * <h3>CAS 三步法</h3>
 * <ol>
 *   <li>SELECT 当前值（读取预期值）</li>
 *   <li>UPDATE SET 新值 WHERE id=? AND 当前值=预期值</li>
 *   <li>判断 affected==0 则抛异常（并发失败）</li>
 * </ol>
 *
 * <h3>为什么需要 CAS</h3>
 * <ul>
 *   <li>防止"先查后改"之间的并发窗口</li>
 *   <li>比悲观锁(FOR UPDATE)性能更好，不阻塞读</li>
 *   <li>比分布式锁更轻量，数据库层面即可保证</li>
 * </ul>
 *
 * @see com.feige.service.domain.payment.service.impl.PaymentServiceImpl#handlePaySuccess  — 支付回调CAS防双履约
 * @see com.feige.service.domain.trade.service.impl.ExchangeServiceImpl#redeem           — 兑换CAS扣库存
 * @see com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl#acceptErrand  — 跑腿CAS防双接单
 */
public final class CasTemplate {

    private CasTemplate() {}

    /*
     * ==================== 模板1：状态机流转 CAS ====================
     *
     * 场景：订单/活动状态从 A 变为 B，防止并发重复流转
     *
     * 示例：支付回调将订单状态从"待支付"变为"已支付"
     */

    // @Transactional(rollbackFor = Exception.class)
    // public void changeStatus(String id, int fromStatus, int toStatus) {
    //     // Step 1: 查询当前记录（可选，用于日志和业务校验）
    //     Entity record = baseMapper.selectById(id);
    //     if (record == null) {
    //         throw new BusinessException(ErrorCode.NOT_FOUND);
    //     }
    //
    //     // Step 2: CAS 原子更新 — WHERE id=? AND status=fromStatus
    //     int affected = baseMapper.update(null,
    //         new LambdaUpdateWrapper<Entity>()
    //             .eq(Entity::getId, id)
    //             .eq(Entity::getStatus, fromStatus)   // CAS条件：当前状态必须是指定值
    //             .set(Entity::getStatus, toStatus)
    //             .set(Entity::getUpdateTime, LocalDateTime.now())
    //     );
    //
    //     // Step 3: 判断并发失败
    //     if (affected == 0) {
    //         log.info("CAS状态流转失败(并发竞争): id={}, from={}, to={}", id, fromStatus, toStatus);
    //         throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED, "操作失败，请重试");
    //     }
    // }

    /*
     * ==================== 模板2：数值增减 CAS（防超卖/防超扣） ====================
     *
     * 场景：库存扣减、积分扣减、余额扣减，防止并发导致负数
     *
     * 示例：兑换商品扣库存
     */

    // @Transactional(rollbackFor = Exception.class)
    // public void deductStock(Long itemId, int quantity) {
    //     // Step 1: 查询当前库存
    //     Item item = itemMapper.selectById(itemId);
    //     if (item == null) {
    //         throw new BusinessException(ErrorCode.NOT_FOUND);
    //     }
    //     if (item.getStock() < quantity) {
    //         throw new BusinessException(ErrorCode.STOCK_INSUFFICIENT);
    //     }
    //
    //     // Step 2: CAS 原子扣减 — WHERE id=? AND stock>=quantity（防超卖）
    //     int affected = itemMapper.update(null,
    //         new LambdaUpdateWrapper<Item>()
    //             .eq(Item::getId, itemId)
    //             .ge(Item::getStock, quantity)         // CAS条件：库存必须足够
    //             .setSql("stock = stock - " + quantity)  // 使用 setSql 做原子减法
    //     );
    //
    //     // Step 3: 判断并发失败
    //     if (affected == 0) {
    //         log.info("CAS库存扣减失败(并发超卖): itemId={}, quantity={}", itemId, quantity);
    //         throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED, "库存不足，请重试");
    //     }
    // }

    /*
     * ==================== 模板3：幂等性 CAS（防重复处理） ====================
     *
     * 场景：支付回调、消息消费等可能重复触发的场景
     *
     * 示例：支付回调防止重复履约
     */

    // @Transactional(rollbackFor = Exception.class)
    // public void handleCallback(String orderNum, String transactionId) {
    //     // Step 1: 查询订单
    //     PayRecord record = getOne(new LambdaQueryWrapper<PayRecord>()
    //         .eq(PayRecord::getOrderNum, orderNum), false);
    //     if (record == null) {
    //         log.warn("回调: 订单不存在 orderNum={}", orderNum);
    //         return;
    //     }
    //
    //     // 幂等检查：已处理则直接返回
    //     if (record.getPayState() != null && record.getPayState() == PayState.PAID.getCode()) {
    //         log.info("回调: 订单已处理 orderNum={}", orderNum);
    //         return;
    //     }
    //
    //     // Step 2: CAS 原子更新 — WHERE id=? AND payState != PAID
    //     int affected = baseMapper.update(null,
    //         new LambdaUpdateWrapper<PayRecord>()
    //             .eq(PayRecord::getId, record.getId())
    //             .ne(PayRecord::getPayState, PayState.PAID.getCode())  // CAS条件：当前状态不是已支付
    //             .set(PayRecord::getPayState, PayState.PAID.getCode())
    //             .set(PayRecord::getTransactionId, transactionId)
    //             .set(PayRecord::getUpdateTime, LocalDateTime.now())
    //     );
    //
    //     // Step 3: 判断并发失败（另一个线程已处理）
    //     if (affected == 0) {
    //         log.info("回调CAS失败(已被并发处理): orderNum={}", orderNum);
    //         return;  // 幂等场景：CAS失败不抛异常，直接返回
    //     }
    //
    //     // 后续业务履约...
    // }

    /*
     * ==================== 注意事项 ====================
     *
     * 1. CAS 必须在 @Transactional 内执行，保证更新和后续操作的原子性
     * 2. CAS 条件字段必须加索引（通常是主键或唯一索引），否则会锁表
     * 3. setSql("field = field - ?") 用于数值原子减法，不要先查再改
     * 4. 幂等场景 CAS 失败可以不抛异常；状态机/库存场景 CAS 失败必须抛异常
     * 5. 日志记录 CAS 失败原因，便于排查并发问题
     */
}
