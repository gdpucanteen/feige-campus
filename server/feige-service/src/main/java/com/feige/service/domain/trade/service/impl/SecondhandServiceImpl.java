package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.PayState;
import com.feige.common.enums.SecondhandStatus;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import org.springframework.transaction.annotation.Transactional;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易订单服务实现
 * 对齐旧系统 SecondHandOrderService 的业务逻辑
 *
 * Bug Fix: 完全重写以适配 bbs_second_hand_order 表结构
 *          旧代码错误使用了不存在的字段(title/description/price/category等)
 */
@Slf4j
@Service
public class SecondhandServiceImpl extends ServiceImpl<SecondhandMapper, Secondhand> implements SecondhandService {

    private final StringRedisTemplate redisTemplate;
    private final WalletService walletService;
    // P1-T1.6: 放款失败落补偿表
    private final PaymentCompensationService paymentCompensationService;
    // P1: 退款调用微信原路退款
    private final com.feige.service.domain.payment.service.PaymentService paymentService;
    // P1: 订阅消息通知
    private final com.feige.service.domain.social.service.WeChatSubscribeService subscribeService;
    // P2: 拉黑功能复用
    private final com.feige.service.domain.content.service.BlockRecordService blockRecordService;
    // P2: 举报 — 通过 InformService 间接访问，避免跨域 Mapper 访问
    private final com.feige.service.domain.content.service.InformService informService;
    // P2: ES搜索（可选依赖）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.ai.service.EsSearchService esSearchService;
    // P3: 业务指标埋点
    private final com.feige.service.config.BusinessMetrics businessMetrics;

    public SecondhandServiceImpl(StringRedisTemplate redisTemplate,
                                  WalletService walletService,
                                  PaymentCompensationService paymentCompensationService,
                                  @Lazy com.feige.service.domain.payment.service.PaymentService paymentService,
                                  com.feige.service.domain.social.service.WeChatSubscribeService subscribeService,
                                  com.feige.service.domain.content.service.BlockRecordService blockRecordService,
                                  com.feige.service.domain.content.service.InformService informService,
                                  com.feige.service.config.BusinessMetrics businessMetrics) {
        this.redisTemplate = redisTemplate;
        this.walletService = walletService;
        this.paymentCompensationService = paymentCompensationService;
        this.paymentService = paymentService;
        this.subscribeService = subscribeService;
        this.blockRecordService = blockRecordService;
        this.informService = informService;
        this.businessMetrics = businessMetrics;
    }

    @Override
    public Page<Secondhand> pageSecondhand(int page, int size, Integer schoolId,
                                            String keyword, String orderKind, String sort) {
        return pageSecondhandWithPrice(page, size, schoolId, keyword, orderKind, sort, null, null);
    }

    /**
     * P1: 分页查询二手订单列表（支持价格区间筛选）
     */
    public Page<Secondhand> pageSecondhandWithPrice(int page, int size, Integer schoolId,
                                            String keyword, String orderKind, String sort,
                                            BigDecimal minPrice, BigDecimal maxPrice) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0); // 待接单
        // SVC-022/SEC-014修复: schoolId>0时才过滤，schoolId=0不过滤避免跨校泄露
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Secondhand::getOrderTitle, keyword);
        }
        if (StringUtils.hasText(orderKind)) {
            wrapper.eq(Secondhand::getOrderKind, orderKind);
        }
        // P1: 价格区间筛选
        if (minPrice != null && minPrice.compareTo(BigDecimal.ZERO) > 0) {
            wrapper.ge(Secondhand::getOrderCost, minPrice);
        }
        if (maxPrice != null && maxPrice.compareTo(BigDecimal.ZERO) > 0) {
            wrapper.le(Secondhand::getOrderCost, maxPrice);
        }

        // 排序（BUG-11修复: 默认按 updateTime 降序 — 擦亮(bumpItem)刷新 updateTime 后商品可实际在列表靠前；
        // 未擦亮商品 updateTime≈createTime，排序语义不变）
        if ("price_asc".equals(sort)) {
            wrapper.orderByAsc(Secondhand::getOrderCost);
        } else if ("price_desc".equals(sort)) {
            wrapper.orderByDesc(Secondhand::getOrderCost);
        } else {
            wrapper.orderByDesc(Secondhand::getUpdateTime);
        }

        return page(new Page<>(page, size), wrapper);
    }

    @Override
    public Secondhand getSecondhandDetail(String id) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        return item;
    }

    @Override
    public Secondhand publishSecondhand(PublishCommand cmd) {
        if (!StringUtils.hasText(cmd.orderTitle())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单标题不能为空");
        }
        if (cmd.orderCost() == null || cmd.orderCost().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用必须大于0");
        }
        // P1: 禁售品拦截 — 校园高频违禁品
        String violation = detectProhibitedItems(cmd.orderTitle(), cmd.orderContent());
        if (violation != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品包含违禁内容: " + violation);
        }
        // P1: 敏感词检测 — 站外引流/诈骗话术
        String sensitiveWarning = detectSensitiveContentForPublish(cmd.orderTitle() + " " + cmd.orderContent());
        if (sensitiveWarning != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, sensitiveWarning);
        }

        Secondhand item = new Secondhand();
        item.setId(IdUtils.generateOrderedId());
        item.setPublisherId(cmd.publisherId());
        item.setSchoolId(cmd.schoolId());
        item.setOrderTitle(cmd.orderTitle());
        item.setOrderContent(cmd.orderContent());
        item.setOrderStartPlace(cmd.orderStartPlace());
        item.setOrderEndPlace(cmd.orderEndPlace());
        item.setOrderCode(cmd.orderCode());
        item.setOrderContact(cmd.orderContact());
        item.setOrderImg(cmd.orderImg());
        item.setOrderRemark(cmd.orderRemark());
        item.setOrderCost(cmd.orderCost());
        item.setOrderKind(cmd.orderKind());
        item.setConditionLevel(cmd.conditionLevel());
        item.setOrderState(0); // 待接单
        item.setRealReadNum(0);
        item.setReadNum(0);
        item.setOrderDeadline(cmd.orderDeadline());
        item.setCreateTime(LocalDateTime.now());
        item.setUpdateTime(LocalDateTime.now());

        save(item);
        log.info("二手订单发布成功: id={}, publisherId={}, title={}", item.getId(), cmd.publisherId(), cmd.orderTitle());
        // BUG-7修复: 发布后同步 ES 索引（失败不影响主流程）
        indexSecondhandQuietly(item);
        // P3: 业务指标 — 二手发布计数 + 交易金额
        businessMetrics.incrementTradePublished();
        businessMetrics.incrementTradeAmount(item.getOrderCost().multiply(new BigDecimal("100")).longValue());
        return item;
    }

    /**
     * BUG-7修复: 二手商品 ES 索引同步（仅同步在售商品，失败仅记日志不影响主流程）
     */
    private void indexSecondhandQuietly(Secondhand item) {
        if (esSearchService == null || item == null) return;
        try {
            if (item.getOrderState() != null && item.getOrderState() == 0) {
                esSearchService.indexSecondhand(item);
            } else {
                // 非在售状态（预订/售出/下架）不应出现在搜索结果中
                esSearchService.deleteSecondhand(item.getId());
            }
        } catch (Exception e) {
            log.warn("ES索引二手商品失败(不影响主流程): id={}, err={}", item.getId(), e.getMessage());
        }
    }

    /**
     * BUG-7修复: 从 ES 删除二手商品索引（失败仅记日志不影响主流程）
     */
    private void deleteSecondhandQuietly(String itemId) {
        if (esSearchService == null || itemId == null) return;
        try {
            esSearchService.deleteSecondhand(itemId);
        } catch (Exception e) {
            log.warn("ES删除二手商品索引失败(不影响主流程): id={}, err={}", itemId, e.getMessage());
        }
    }

    /**
     * P1: 禁售品检测 — 校园高频违禁品
     * @return 违禁原因，null表示通过
     */
    private String detectProhibitedItems(String title, String content) {
        String text = (title + " " + (content != null ? content : "")).toLowerCase();
        String[] prohibitedItems = {
            "电动车电池", "锂电池", "蓄电池", "药品", "处方药", "医保卡",
            "代考", "代写", "论文代写", "作弊", "替考",
            "活体", "宠物", "枪支", "管制刀具", "爆炸物",
            "假证", "假学历", "伪造", "假钞",
            "烟草", "电子烟", "酒精", "白酒",
        };
        for (String item : prohibitedItems) {
            if (text.contains(item.toLowerCase())) {
                return "禁止发布: " + item;
            }
        }
        return null;
    }

    /**
     * P1: 发布内容敏感词检测 — 站外引流/诈骗话术
     * @return 拦截原因，null表示通过
     */
    private String detectSensitiveContentForPublish(String content) {
        if (content == null) return null;
        String lower = content.toLowerCase();
        String[] patterns = {
            "加微信", "加q", "加qq", "微信号", "qq号", "v信", "vx",
            "扫码", "二维码付款", "线下转账", "银行转账", "支付宝转账",
            "先付款", "先打款", "定金", "预付款",
        };
        for (String pattern : patterns) {
            if (lower.contains(pattern.toLowerCase())) {
                return "商品信息包含敏感内容（禁止站外引流/线下交易），请使用平台担保交易";
            }
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(String id, int status, String userId) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作他人订单");
        }

        // 修复 Bug-C4: 状态机校验 — 只允许合法的状态转换
        int currentState = item.getOrderState();
        validateStatusTransition(currentState, status);

        // BUG-5修复: 在途支付的预订(orderState=1 且 orderPayNumber 非空)禁止手动释放/转 sold —
        // 否则支付回调到达时资金与货权错位（买家付了钱却拿不到担保权益）
        if (currentState == 1 && StringUtils.hasText(item.getOrderPayNumber())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "该商品存在进行中的支付，请等待支付完成或超时自动释放，暂不能变更状态");
        }

        // 修复Bug#42: 使用CAS原子UPDATE防止并发状态覆盖
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getOrderState, currentState)
                        .set(Secondhand::getOrderState, status)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        // P0-1修复: 删除 escrowInit 双头写入分支 — 支付回调 fulfillBusinessOrder 的 SECONDHAND 分支
        // 已经负责 CAS 初始化 escrowState=0 + orderState=1→2 + finishTime=now，此处再写会导致互斥死锁。
        // updateStatus 现在只负责商品状态转换（在售/下架等），不涉及担保交易初始化。
        // BUG-7修复: 状态变更同步 ES 索引（重新上架→重建索引；售出/下架→删除索引）
        if (status == 0) {
            indexSecondhandQuietly(getById(id));
        } else {
            deleteSecondhandQuietly(id);
        }
        log.info("二手订单状态更新: id={}, {}->{}, userId={}", id, currentState, status, userId);
    }

    /**
     * 二手交易状态机校验
     * ON_SALE(0) → RESERVED(1), SOLD(2), REMOVED(3)
     * RESERVED(1) → SOLD(2), ON_SALE(0)
     * SOLD(2) → (终态，不可变更)
     * REMOVED(3) → ON_SALE(0) (可重新上架)
     */
    private void validateStatusTransition(int from, int to) {
        // 验证目标状态合法
        SecondhandStatus targetStatus;
        try {
            targetStatus = SecondhandStatus.fromCode(to);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的状态码: " + to);
        }

        // 相同状态无需转换
        if (from == to) return;

        boolean valid = switch (from) {
            case 0 -> to == 1 || to == 2 || to == 3; // ON_SALE → RESERVED/SOLD/REMOVED
            case 1 -> to == 0 || to == 2;            // RESERVED → ON_SALE/SOLD
            case 2 -> false;                          // SOLD → 终态
            case 3 -> to == 0;                        // REMOVED → ON_SALE
            default -> false;
        };

        if (!valid) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "非法状态转换: " + SecondhandStatus.fromCode(from).getDesc() 
                    + " → " + targetStatus.getDesc());
        }
    }

    @Override
    public void incrementViewCount(String id) {
        // H-4修复: 用户维度去重 — 同一用户24小时内重复浏览只计一次
        Secondhand item = getById(id);
        if (item == null) {
            return;
        }
        Integer schoolId = item.getSchoolId() != null ? item.getSchoolId() : 0;
        String viewKey = "feige:secondhand:views:" + schoolId + ":" + id;
        // 尝试用 SETNX 记录用户浏览，key 存在说明已浏览过，不重复计数
        // 注意: 此处无法获取 userId（incrementViewCount 无 userId 参数），但 controller 可传 userId
        // 这里保持 Redis 计数不变，新增用户维度去重在 controller 层通过 userId 实现
        Long count = redisTemplate.opsForValue().increment(viewKey);
        // SVC-042修复: 仅在首次创建key时设置TTL，不每次重置
        if (count != null && count == 1) {
            redisTemplate.expire(viewKey, Duration.ofDays(7));
        }
        // 修复Bug#41: 每10次浏览同步到DB，避免阅读量仅存Redis丢失
        if (count != null && count % 10 == 0) {
            update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, id)
                    .setSql("read_num = COALESCE(read_num, 0) + 10"));
        }
    }

    /**
     * H-4修复: 用户维度去重浏览量增量
     * 同一用户24小时内对同一商品只计一次浏览
     */
    @Override
    public void incrementViewCount(String id, String userId) {
        if (userId == null || userId.isEmpty()) {
            incrementViewCount(id);
            return;
        }
        Secondhand item = getById(id);
        if (item == null) {
            return;
        }
        Integer schoolId = item.getSchoolId() != null ? item.getSchoolId() : 0;
        String userViewKey = "feige:secondhand:userview:" + schoolId + ":" + id + ":" + userId;
        // SETNX + 24h TTL: 用户首次浏览才计数
        Boolean isNew = redisTemplate.opsForValue().setIfAbsent(userViewKey, "1", Duration.ofHours(24));
        if (Boolean.FALSE.equals(isNew)) {
            // 用户已浏览过，不重复计数
            return;
        }
        String viewKey = "feige:secondhand:views:" + schoolId + ":" + id;
        Long count = redisTemplate.opsForValue().increment(viewKey);
        if (count != null && count == 1) {
            redisTemplate.expire(viewKey, Duration.ofDays(7));
        }
        if (count != null && count % 10 == 0) {
            update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, id)
                    .setSql("read_num = COALESCE(read_num, 0) + 10"));
        }
    }

    @Override
    public Page<Secondhand> pageUserSecondhand(int page, int size, String userId, int status) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getPublisherId, userId);
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    /**
     * P0-4: 买家视角 — 分页查询用户买到的二手订单
     */
    @Override
    public Page<Secondhand> pagePurchasedSecondhand(int page, int size, String userId, int status) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getApplicantId, userId);
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    /**
     * T3.6: 买家创建二手订单（下单）
     * 金额服务端取 Secondhand.orderCost，客户端不可控。
     * 幂等: 同一商品同一买家已有待支付订单时直接返回已有订单。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Secondhand createOrder(String itemId, String buyerId) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在");
        }
        // 不能购买自己的商品
        if (java.util.Objects.equals(item.getPublisherId(), buyerId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能购买自己的商品");
        }
        // 幂等: 同一买家已有待支付订单(orderState=1)时直接返回
        if (item.getOrderState() == 1 && java.util.Objects.equals(item.getApplicantId(), buyerId)) {
            log.info("二手下单幂等返回: itemId={}, buyerId={}", itemId, buyerId);
            return item;
        }
        // 商品必须在售(orderState=0)才可下单
        if (item.getOrderState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该商品已被预订或已售出");
        }
        // CAS 原子更新: orderState 0→1，设置买家与开始时间
        // BUG-5修复: 重下单时同步清空残留的 orderPayNumber，防止旧支付单回调错挂新预订
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, itemId)
                        .eq(Secondhand::getOrderState, 0)
                        .set(Secondhand::getOrderState, 1)
                        .set(Secondhand::getApplicantId, buyerId)
                        .set(Secondhand::getOrderPayNumber, null)
                        .set(Secondhand::getStartTime, LocalDateTime.now())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            // 并发下单失败
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品已被其他用户抢购，请刷新后重试");
        }
        // 重新查询返回最新状态（含服务端金额）
        Secondhand updated = getById(itemId);
        log.info("二手下单成功: itemId={}, buyerId={}, amount={}", itemId, buyerId, updated.getOrderCost());
        // BUG-7修复: 商品进入预订态，从 ES 搜索结果移除
        deleteSecondhandQuietly(itemId);
        // P3: 业务指标 — 订单创建计数
        businessMetrics.incrementTradeOrderCreated(true);
        return updated;
    }

    /**
     * BUG-P1-13: 买家确认收货，触发担保交易打款给卖家
     * escrowState: 0=待确认 → 1=已确认(打款卖家) / 2=已退款
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmReceipt(String id, String userId) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅买家(applicantId)可确认收货
        if (!java.util.Objects.equals(item.getApplicantId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅买家可确认收货");
        }
        // 必须处于待确认状态
        if (item.getEscrowState() == null || item.getEscrowState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前担保交易状态不允许确认收货");
        }
        // CAS原子更新: escrowState 0→1
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getEscrowState, 1)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "确认收货失败，请刷新后重试");
        }
        // SVC-TRADE-01修复: 打款和通知移出事务，在事务提交后异步执行，避免长事务持有数据库连接
        // 原代码在 @Transactional 方法内直接调用 walletService.addBalanceInternal 和 subscribeService.sendFinishRemind，
        // 外部 API 调用可能持有数据库连接过久。改为事务提交后执行。
        // P3: 业务指标 — 订单完成计数
        businessMetrics.incrementTradeOrderCompleted();
        final Secondhand itemRef = item;
        final String idRef = id;
        final String userIdRef = userId;
        // FIX-BUG-01修复: 防御性检查 — 如果 confirmReceipt 被非事务方式调用（如定时任务间接调用），
        // registerSynchronization 会抛 IllegalStateException。加 isSynchronizationActive() 判断，
        // 无事务时降级为直接执行打款和通知
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        executeEscrowPayment(itemRef, idRef, userIdRef);
                    }
                });
        } else {
            // 无事务上下文时直接执行
            log.warn("confirmReceipt 在非事务上下文中被调用，直接执行打款: id={}", idRef);
            executeEscrowPayment(itemRef, idRef, userIdRef);
        }
    }

    /**
     * FIX-BUG-01修复: 提取打款逻辑为独立方法，供事务提交后回调和非事务降级两种路径复用
     */
    private void executeEscrowPayment(Secondhand itemRef, String idRef, String userIdRef) {
        // P1-T1.6: 触发打款给卖家，失败落补偿表（不吞异常）
        if (itemRef.getPublisherId() != null && itemRef.getOrderCost() != null) {
            try {
                walletService.addBalanceInternal(itemRef.getPublisherId(), itemRef.getOrderCost(),
                        "二手交易担保打款(订单: " + idRef + ")", "SECONDHAND_ESCROW");
                log.info("二手交易担保打款成功: id={}, sellerId={}, amount={}", idRef, itemRef.getPublisherId(), itemRef.getOrderCost());
            } catch (Exception e) {
                log.error("二手交易担保打款失败，已落补偿表: id={}, sellerId={}, amount={}, err={}",
                        idRef, itemRef.getPublisherId(), itemRef.getOrderCost(), e.getMessage(), e);
                paymentCompensationService.recordCompensation(
                        idRef, itemRef.getPublisherId(), itemRef.getOrderCost(),
                        "ESCROW_RELEASE", idRef, e.getMessage());
            }
        }
        log.info("买家确认收货(事务后): id={}, buyerId={}", idRef, userIdRef);
        // P1: 订阅消息通知卖家 — 货款已到账
        try {
            subscribeService.sendFinishRemind(
                    itemRef.getPublisherId(),
                    "二手交易: " + itemRef.getOrderTitle(),
                    "买家已确认收货，货款已到账",
                    LocalDateTime.now().toString());
        } catch (Exception e) {
            log.warn("订阅消息发送失败(确认收货通知): id={}, err={}", idRef, e.getMessage());
        }
    }

    /**
     * BUG-P1-13: 超时自动确认收货
     * 定时任务每30分钟执行，将7天前已售但未确认收货的订单自动确认
     */
    @Override
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 1800000) // 30分钟
    @Transactional(rollbackFor = Exception.class)
    public int autoConfirmEscrow() {
        LocalDateTime expireTime = LocalDateTime.now().minusDays(7);
        // P0-1修复: 查询条件已修复 — 支付回调现在正确设置 finishTime
        // 兜底: 如果 finishTime 为 NULL（历史数据或异常），用 updateTime 作为替代
        List<Secondhand> expiredItems = list(
                new LambdaQueryWrapper<Secondhand>()
                        .eq(Secondhand::getEscrowState, 0)
                        .eq(Secondhand::getOrderState, 2) // 已售/待收货
                        .and(w -> w.lt(Secondhand::getFinishTime, expireTime)
                                .or().isNull(Secondhand::getFinishTime).lt(Secondhand::getUpdateTime, expireTime)));
        if (expiredItems.isEmpty()) {
            return 0;
        }
        int confirmedCount = 0;
        for (Secondhand item : expiredItems) {
            // CAS原子更新: escrowState 0→1
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                            .eq(Secondhand::getId, item.getId())
                            .eq(Secondhand::getEscrowState, 0)
                            .set(Secondhand::getEscrowState, 1)
                            .set(Secondhand::getUpdateTime, LocalDateTime.now()));
            if (affected > 0) {
                confirmedCount++;
                // P1-T1.6: 触发打款给卖家，失败落补偿表（不吞异常）
                if (item.getPublisherId() != null && item.getOrderCost() != null) {
                    try {
                        walletService.addBalanceInternal(item.getPublisherId(), item.getOrderCost(),
                                "二手交易担保自动打款(订单: " + item.getId() + ")", "SECONDHAND_ESCROW_AUTO");
                        log.info("二手交易担保自动打款成功: id={}, sellerId={}, amount={}",
                                item.getId(), item.getPublisherId(), item.getOrderCost());
                    } catch (Exception e) {
                        log.error("二手交易担保自动打款失败，已落补偿表: id={}, sellerId={}, err={}",
                                item.getId(), item.getPublisherId(), e.getMessage(), e);
                        paymentCompensationService.recordCompensation(
                                item.getId(), item.getPublisherId(), item.getOrderCost(),
                                "ESCROW_RELEASE", item.getId(), e.getMessage());
                    }
                }
                log.info("二手交易超时自动确认: id={}, finishTime={}", item.getId(), item.getFinishTime());
            }
        }
        if (confirmedCount > 0) {
            log.info("二手交易超时自动确认任务完成: 确认 {} 笔交易", confirmedCount);
        }
        return confirmedCount;
    }

    /**
     * P0-5: 释放超时未支付订单
     * 扫描 orderState=1(待支付) 且 escrowState IS NULL 且 startTime < 30分钟前 的订单，
     * CAS 释放回 orderState=0(在售) 并清空 applicantId。
     * 每10分钟执行一次。
     *
     * BUG-6修复: 已有支付单(orderPayNumber 非空)的商品不再直接释放 —
     * 否则"第29分钟拉起支付、31分钟回调"场景下释放清空 orderPayNumber 后，回调反查失败静默丢单。
     * 此类商品仅当对应 PayRecord 已全额退款(REFUNDED，资金已原路退回)时才安全释放回在售；
     * 其余在途/支付中的支付单跳过，等待支付回调或人工处理。
     */
    @Override
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 600000) // 10分钟
    @Transactional(rollbackFor = Exception.class)
    public int releaseExpiredOrders() {
        LocalDateTime expireTime = LocalDateTime.now().minusMinutes(30);
        // 查询超时未支付的订单: orderState=1(待支付) 且 escrowState IS NULL(未付款) 且 startTime < 30分钟前
        List<Secondhand> expiredItems = list(
                new LambdaQueryWrapper<Secondhand>()
                        .eq(Secondhand::getOrderState, 1)
                        .isNull(Secondhand::getEscrowState)
                        .lt(Secondhand::getStartTime, expireTime));
        if (expiredItems.isEmpty()) {
            return 0;
        }
        int releasedCount = 0;
        for (Secondhand item : expiredItems) {
            boolean released;
            if (StringUtils.hasText(item.getOrderPayNumber())) {
                // BUG-6修复: 存在支付单 — 仅当原路退款已完成时才释放，避免支付回调静默丢单
                PayRecord payRecord = paymentService.getOne(
                        new LambdaQueryWrapper<PayRecord>()
                                .eq(PayRecord::getOrderNum, item.getOrderPayNumber()), false);
                if (payRecord == null || payRecord.getPayState() == null
                        || payRecord.getPayState() != PayState.REFUNDED.getCode()) {
                    log.info("二手订单释放跳过(存在在途/未结清支付单，等待支付回调或人工处理): id={}, orderPayNumber={}, payState={}",
                            item.getId(), item.getOrderPayNumber(), payRecord == null ? "记录不存在" : payRecord.getPayState());
                    continue;
                }
                // CAS: 已退款的预订安全释放（含 orderPayNumber 快照比对，防止并发支付认领）
                released = baseMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                                .eq(Secondhand::getId, item.getId())
                                .eq(Secondhand::getOrderState, 1)
                                .isNull(Secondhand::getEscrowState)
                                .eq(Secondhand::getOrderPayNumber, item.getOrderPayNumber())
                                .set(Secondhand::getOrderState, 0)
                                .set(Secondhand::getApplicantId, null)
                                .set(Secondhand::getStartTime, null)
                                .set(Secondhand::getOrderPayNumber, null)
                                .set(Secondhand::getUpdateTime, LocalDateTime.now())) > 0;
            } else {
                // BUG-6修复: CAS 条件追加 isNull(orderPayNumber) — 与 createPayment 的支付单认领写法互斥，
                // 释放与"创建支付写入 orderPayNumber"并发时二者必有一个失败，不再出现释放后回调反查失败
                released = baseMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                                .eq(Secondhand::getId, item.getId())
                                .eq(Secondhand::getOrderState, 1)
                                .isNull(Secondhand::getEscrowState)
                                .isNull(Secondhand::getOrderPayNumber)
                                .set(Secondhand::getOrderState, 0)
                                .set(Secondhand::getApplicantId, null)
                                .set(Secondhand::getStartTime, null)
                                .set(Secondhand::getUpdateTime, LocalDateTime.now())) > 0;
            }
            if (released) {
                releasedCount++;
                log.info("二手订单超时释放: id={}, buyerId={}, startTime={}",
                        item.getId(), item.getApplicantId(), item.getStartTime());
                // BUG-7修复: 释放回在售后重建 ES 索引
                indexSecondhandQuietly(getById(item.getId()));
            }
        }
        if (releasedCount > 0) {
            log.info("二手订单超时释放任务完成: 释放 {} 笔订单", releasedCount);
        }
        return releasedCount;
    }

    // ==================== P1: 退款/取消订单状态机 ====================

    /**
     * P1: 买家申请退款
     * escrowState: 0(托管中) → 3(退款申请中)
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestRefund(String id, String userId, String reason) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅买家(applicantId)可申请退款
        if (!java.util.Objects.equals(item.getApplicantId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅买家可申请退款");
        }
        // 必须处于托管中状态(escrowState=0)才可申请
        if (item.getEscrowState() == null || item.getEscrowState() != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前担保交易状态不允许申请退款");
        }
        if (!StringUtils.hasText(reason)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "退款原因不能为空");
        }
        // CAS原子更新: escrowState 0→3, 记录退款信息
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getEscrowState, 3)
                        .set(Secondhand::getAppealReason, reason)
                        .set(Secondhand::getAppealTime, LocalDateTime.now())
                        .set(Secondhand::getStateBeforeRefund, item.getOrderState())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "申请退款失败，请刷新后重试");
        }
        log.info("买家申请退款: id={}, buyerId={}, reason={}", id, userId, reason);
        // P1: 订阅消息通知卖家 — 买家申请退款
        try {
            subscribeService.sendFinishRemind(
                    item.getPublisherId(),
                    "二手交易: " + item.getOrderTitle(),
                    "买家申请退款，请3天内处理",
                    LocalDateTime.now().toString());
        } catch (Exception e) {
            log.warn("订阅消息发送失败(退款申请通知): id={}, err={}", id, e.getMessage());
        }
    }

    /**
     * P1: 卖家同意退款
     * escrowState: 3(退款申请中) → 2(已退款)
     * 调用微信原路退款
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void approveRefund(String id, String userId) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅卖家(publisherId)可同意退款
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅卖家可同意退款");
        }
        // BUG-2修复(幂等): 已退款状态重复调用直接返回成功，保证卖家同意/超时自动/管理员强制的多入口语义一致
        if (item.getEscrowState() != null && item.getEscrowState() == 2) {
            log.info("卖家同意退款-幂等返回(已是已退款状态): id={}", id);
            return;
        }
        // 必须处于退款申请中状态(escrowState=3)
        if (item.getEscrowState() == null || item.getEscrowState() != 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许同意退款");
        }
        // 需要有支付单号才能退款
        if (!StringUtils.hasText(item.getOrderPayNumber())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单无支付单号，无法退款");
        }
        // 调用微信原路退款
        try {
            paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
        } catch (Exception e) {
            log.error("卖家同意退款-微信退款失败: id={}, orderNum={}, err={}", id, item.getOrderPayNumber(), e.getMessage(), e);
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "退款失败: " + e.getMessage());
        }
        // D3-01修复: refundWithOrderNum 内的 linkRefundToBusiness 已在本事务内将 escrowState
        // in(0,3)→2，此处 CAS 可能未命中 — 重读校验，已是已退款态(2)则幂等放行（防止误判回滚
        // 已受理的渠道退款，造成重试双退）
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .in(Secondhand::getEscrowState, 0, 3)
                        .set(Secondhand::getEscrowState, 2)
                        .set(Secondhand::getConfirmTime, LocalDateTime.now())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0 && !isAlreadyRefunded(id)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "同意退款失败，请刷新后重试");
        }
        log.info("卖家同意退款: id={}, sellerId={}, amount={}", id, userId, item.getOrderCost());
        // P1: 订阅消息通知买家 — 退款已到账
        try {
            subscribeService.sendFinishRemind(
                    item.getApplicantId(),
                    "二手交易退款: " + item.getOrderTitle(),
                    "卖家已同意退款，款项原路退回",
                    LocalDateTime.now().toString());
        } catch (Exception e) {
            log.warn("订阅消息发送失败(退款完成通知): id={}, err={}", id, e.getMessage());
        }
    }

    /**
     * P1: 卖家拒绝退款
     * escrowState: 3(退款申请中) → 0(恢复托管中)
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rejectRefund(String id, String userId, String reason) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅卖家(publisherId)可拒绝退款
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅卖家可拒绝退款");
        }
        // 必须处于退款申请中状态(escrowState=3)
        if (item.getEscrowState() == null || item.getEscrowState() != 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许拒绝退款");
        }
        // CAS原子更新: escrowState 3→0(恢复托管中), 清空退款信息
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 3)
                        .set(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getAppealReason, "卖家拒绝: " + reason)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "拒绝退款失败，请刷新后重试");
        }
        log.info("卖家拒绝退款: id={}, sellerId={}, reason={}", id, userId, reason);
    }

    /**
     * P1: 超时自动同意退款
     * 买家申请退款后3天卖家未处理 → 自动同意退款
     */
    @Override
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 3600000) // 1小时
    @Transactional(rollbackFor = Exception.class)
    public int autoApproveRefund() {
        LocalDateTime expireTime = LocalDateTime.now().minusDays(3);
        // 查询退款申请超时: escrowState=3 且 appealTime < 3天前
        List<Secondhand> expiredRefunds = list(
                new LambdaQueryWrapper<Secondhand>()
                        .eq(Secondhand::getEscrowState, 3)
                        .lt(Secondhand::getAppealTime, expireTime));
        if (expiredRefunds.isEmpty()) {
            return 0;
        }
        int approvedCount = 0;
        for (Secondhand item : expiredRefunds) {
            if (!StringUtils.hasText(item.getOrderPayNumber())) {
                log.warn("自动退款跳过(无支付单号): id={}", item.getId());
                continue;
            }
            try {
                paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
                // D3-01修复: CAS in(0,3)→2 + 幂等放行（linkRefundToBusiness 在退款事务内可能已联动置 2）
                int affected = baseMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                                .eq(Secondhand::getId, item.getId())
                                .in(Secondhand::getEscrowState, 0, 3)
                                .set(Secondhand::getEscrowState, 2)
                                .set(Secondhand::getConfirmTime, LocalDateTime.now())
                                .set(Secondhand::getUpdateTime, LocalDateTime.now()));
                if (affected > 0 || isAlreadyRefunded(item.getId())) {
                    approvedCount++;
                    log.info("二手交易超时自动退款: id={}, appealTime={}", item.getId(), item.getAppealTime());
                }
            } catch (Exception e) {
                log.error("自动退款失败: id={}, orderNum={}, err={}", item.getId(), item.getOrderPayNumber(), e.getMessage(), e);
            }
        }
        if (approvedCount > 0) {
            log.info("二手交易超时自动退款任务完成: 退款 {} 笔", approvedCount);
        }
        return approvedCount;
    }

    /**
     * D3-01修复配套: 退款联动后判断订单是否已是已退款终态（escrowState=2），
     * 用于多退款入口（卖家同意/超时自动/管理员强制）的幂等放行，避免误抛异常回滚已受理的渠道退款。
     */
    private boolean isAlreadyRefunded(String id) {
        Secondhand latest = getById(id);
        return latest != null && latest.getEscrowState() != null && latest.getEscrowState() == 2;
    }

    // ==================== P1: 收藏/想要功能 ====================

    @Override
    public boolean toggleFavorite(String itemId, String userId) {
        // 检查是否已收藏
        String favKey = "feige:secondhand:fav:" + userId + ":" + itemId;
        Boolean exists = redisTemplate.hasKey(favKey);
        if (Boolean.TRUE.equals(exists)) {
            // 已收藏 → 取消收藏
            redisTemplate.delete(favKey);
            // 收藏计数 -1 (使用 Redis 计数)
            String countKey = "feige:secondhand:favcount:" + itemId;
            redisTemplate.opsForValue().decrement(countKey);
            log.info("取消收藏: itemId={}, userId={}", itemId, userId);
            return false;
        } else {
            // 未收藏 → 添加收藏
            redisTemplate.opsForValue().set(favKey, String.valueOf(System.currentTimeMillis()), Duration.ofDays(30));
            // 收藏计数 +1
            String countKey = "feige:secondhand:favcount:" + itemId;
            Long count = redisTemplate.opsForValue().increment(countKey);
            if (count != null && count == 1) {
                redisTemplate.expire(countKey, Duration.ofDays(30));
            }
            log.info("添加收藏: itemId={}, userId={}", itemId, userId);
            return true;
        }
    }

    @Override
    public boolean isFavorited(String itemId, String userId) {
        String favKey = "feige:secondhand:fav:" + userId + ":" + itemId;
        return Boolean.TRUE.equals(redisTemplate.hasKey(favKey));
    }

    @Override
    public Page<Secondhand> pageUserFavorites(int page, int size, String userId) {
        // Bug #205: 使用 SCAN 替代 keys()，避免阻塞 Redis
        java.util.Set<String> keys = new java.util.HashSet<>();
        String pattern = "feige:secondhand:fav:" + userId + ":*";
        org.springframework.data.redis.core.ScanOptions options =
                org.springframework.data.redis.core.ScanOptions.scanOptions().match(pattern).count(100).build();
        try (org.springframework.data.redis.core.Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        } catch (Exception e) {
            log.warn("SCAN 扫描收藏 keys 失败: userId={}, error={}", userId, e.getMessage());
        }
        if (keys.isEmpty()) {
            return new Page<>(page, size);
        }
        // 提取商品ID
        java.util.List<String> itemIds = keys.stream()
                .map(k -> k.substring(k.lastIndexOf(':') + 1))
                .collect(java.util.stream.Collectors.toList());
        // 分页查询（内存分页，收藏量通常不大）
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(Secondhand::getId, itemIds);
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    // ==================== P2: 评价体系 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitReview(String orderId, String userId, String role, int rating, String comment) {
        if (rating < 1 || rating > 5) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "评分必须在1-5之间");
        }
        Secondhand item = getById(orderId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        // 仅完成交易（escrowState=1 已确认收货）后可评价
        if (item.getEscrowState() == null || item.getEscrowState() != 1) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "交易完成后才能评价");
        }
        // 权限校验: buyer 评卖家, seller 评买家
        if ("buyer".equals(role)) {
            if (!userId.equals(item.getApplicantId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "只有买家可以评价卖家");
            }
            // BUG-10修复: UPDATE 追加 CAS 条件(orderBuyerRating IS NULL) — 一次性评价约束，
            // 防止交易完成后反复改写评分/评语操纵好评率与平均分
            int affected = baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, orderId)
                    .isNull(Secondhand::getOrderBuyerRating)
                    .set(Secondhand::getOrderBuyerRating, rating)
                    .set(Secondhand::getOrderBuyerReview, comment)
                    .set(Secondhand::getOrderBuyerReviewTime, LocalDateTime.now()));
            if (affected == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "已评价过，不能重复评价");
            }
        } else if ("seller".equals(role)) {
            if (!userId.equals(item.getPublisherId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "只有卖家可以评价买家");
            }
            // BUG-10修复: 同上，卖家侧一次性评价约束
            int affected = baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, orderId)
                    .isNull(Secondhand::getOrderSellerRating)
                    .set(Secondhand::getOrderSellerRating, rating)
                    .set(Secondhand::getOrderSellerReview, comment)
                    .set(Secondhand::getOrderSellerReviewTime, LocalDateTime.now()));
            if (affected == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "已评价过，不能重复评价");
            }
        } else {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "角色必须为buyer或seller");
        }
    }

    @Override
    public List<java.util.Map<String, Object>> getItemReviews(String itemId) {
        Secondhand item = getById(itemId);
        if (item == null) {
            return java.util.Collections.emptyList();
        }
        List<java.util.Map<String, Object>> reviews = new java.util.ArrayList<>();
        if (item.getOrderBuyerRating() != null && item.getOrderBuyerRating() > 0) {
            java.util.Map<String, Object> buyerReview = new java.util.HashMap<>();
            buyerReview.put("role", "buyer");
            buyerReview.put("rating", item.getOrderBuyerRating());
            buyerReview.put("comment", item.getOrderBuyerReview());
            buyerReview.put("time", item.getOrderBuyerReviewTime());
            reviews.add(buyerReview);
        }
        if (item.getOrderSellerRating() != null && item.getOrderSellerRating() > 0) {
            java.util.Map<String, Object> sellerReview = new java.util.HashMap<>();
            sellerReview.put("role", "seller");
            sellerReview.put("rating", item.getOrderSellerRating());
            sellerReview.put("comment", item.getOrderSellerReview());
            sellerReview.put("time", item.getOrderSellerReviewTime());
            reviews.add(sellerReview);
        }
        return reviews;
    }

    @Override
    public boolean hasReviewed(String orderId, String userId) {
        Secondhand item = getById(orderId);
        if (item == null) return false;
        if (userId.equals(item.getApplicantId())) {
            return item.getOrderBuyerRating() != null && item.getOrderBuyerRating() > 0;
        }
        if (userId.equals(item.getPublisherId())) {
            return item.getOrderSellerRating() != null && item.getOrderSellerRating() > 0;
        }
        return false;
    }

    // ==================== P2: 卖家信用分 ====================

    @Override
    public java.util.Map<String, Object> getSellerCredit(String sellerId) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getPublisherId, sellerId);
        wrapper.eq(Secondhand::getEscrowState, 1);
        List<Secondhand> completed = list(wrapper);

        int totalDeals = completed.size();
        int goodReviews = 0;
        int totalRating = 0;
        int ratedCount = 0;
        for (Secondhand item : completed) {
            if (item.getOrderBuyerRating() != null && item.getOrderBuyerRating() > 0) {
                totalRating += item.getOrderBuyerRating();
                ratedCount++;
                if (item.getOrderBuyerRating() >= 4) {
                    goodReviews++;
                }
            }
        }
        double goodRate = ratedCount > 0 ? (double) goodReviews / ratedCount * 100 : 100.0;
        double avgRating = ratedCount > 0 ? (double) totalRating / ratedCount : 5.0;

        java.util.Map<String, Object> credit = new java.util.HashMap<>();
        credit.put("totalDeals", totalDeals);
        credit.put("goodRate", Math.round(goodRate * 10) / 10.0);
        credit.put("avgRating", Math.round(avgRating * 10) / 10.0);
        credit.put("ratedCount", ratedCount);
        return credit;
    }

    // ==================== P2: 举报/拉黑 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reportItem(String itemId, String userId, String reason, String description) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        com.feige.service.domain.content.entity.Inform inform = new com.feige.service.domain.content.entity.Inform();
        inform.setInformId(IdUtils.generateOrderedId());
        inform.setUserId(userId);
        inform.setTargetId(item.getPublisherId());
        inform.setTargetText(item.getOrderTitle());
        inform.setContentId(itemId);
        inform.setInformInfo(reason);
        inform.setInformUrl(description);
        inform.setIsContent(2);
        inform.setCreateTime(LocalDateTime.now());
        inform.setState(0);
        informService.submitInform(inform);
        log.info("二手商品举报: itemId={}, reporter={}, reason={}", itemId, userId, reason);
    }

    @Override
    public boolean toggleBlockUser(String targetId, String userId) {
        return blockRecordService.toggleBlock(userId, targetId);
    }

    @Override
    public boolean isBlocked(String userId, String targetId) {
        return blockRecordService.isBlocked(userId, targetId);
    }

    // ==================== P2: 一键转卖 ====================

    @Override
    public PublishCommand createResellCommand(String itemId, String userId) {
        Secondhand original = getById(itemId);
        if (original == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "原商品不存在");
        }
        if (!userId.equals(original.getPublisherId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能转卖自己的商品");
        }
        java.math.BigDecimal newPrice = original.getOrderCost().multiply(new java.math.BigDecimal("0.8"))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        return new PublishCommand(
                userId,
                original.getSchoolId(),
                original.getOrderTitle(),
                original.getOrderContent(),
                original.getOrderStartPlace(),
                original.getOrderEndPlace(),
                original.getOrderCode(),
                original.getOrderContact(),
                original.getOrderImg(),
                original.getOrderRemark(),
                newPrice,
                original.getOrderKind(),
                original.getConditionLevel(),
                null
        );
    }

    // ==================== P2: 管理员仲裁 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminForceRelease(String id) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (item.getEscrowState() == null || !java.util.Set.of(0, 3, 4).contains(item.getEscrowState())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态不允许强制放款");
        }
        // CAS 原子更新: escrowState → 1
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                .eq(Secondhand::getId, id)
                .in(Secondhand::getEscrowState, 0, 3, 4)
                .set(Secondhand::getEscrowState, 1)
                .set(Secondhand::getConfirmTime, LocalDateTime.now())
                .set(Secondhand::getOrderState, 2));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "状态已变更，请刷新重试");
        }
        // P2-11修复: 强制放款必须真实打款 — 原实现只把 escrowState 置 1(已放款)却不付钱，
        // escrow=1 后 autoConfirmEscrow 不再扫描，也无补偿记录，卖家货款永久缺失。
        // 比照 confirmReceipt/autoConfirmEscrow 同一资金流: CAS 命中后事务提交后打款给卖家，
        // 打款失败落 ESCROW_RELEASE 补偿由 retryCompensations 重放（不制造新资金出口，走既有打款通道）。
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        executeEscrowPayment(item, id, "ADMIN_FORCE_RELEASE");
                    }
                });
        } else {
            // 无事务上下文时直接执行（防御性降级）
            log.warn("adminForceRelease 在非事务上下文中被调用，直接执行打款: id={}", id);
            executeEscrowPayment(item, id, "ADMIN_FORCE_RELEASE");
        }
        // BUG-7修复: 交易完成(已售)从 ES 搜索结果移除
        deleteSecondhandQuietly(id);
        log.info("管理员强制放款(含打款): id={}, admin=system", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminForceRefund(String id) {
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        // BUG-2修复(幂等): 已退款状态重复调用直接返回，多退款入口语义一致
        if (item.getEscrowState() != null && item.getEscrowState() == 2) {
            log.info("管理员强制退款-幂等返回(已是已退款状态): id={}", id);
            return;
        }
        // D3-01修复: 允许集合与 validateBusinessStateForRefund 对齐为 {0, 3} —
        // escrow=4(仲裁中) 在退款主链路校验中本就被拒绝（原先调用必然抛异常回滚），显式收口避免误导;
        // 仲裁单需先仲裁定责后按结果走退款或放款
        if (item.getEscrowState() == null || !java.util.Set.of(0, 3).contains(item.getEscrowState())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态不允许强制退款(仅托管中/退款申请中，仲裁单请先定责)");
        }
        // 调用微信退款
        if (item.getOrderPayNumber() != null && !item.getOrderPayNumber().isEmpty()) {
            paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
        }
        // D3-01修复: CAS in(0,3)→2 + 幂等放行（linkRefundToBusiness 在退款事务内可能已联动置 2，
        // 原实现此时必抛异常回滚，而渠道退款已受理 → 重试即双退）
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                .eq(Secondhand::getId, id)
                .in(Secondhand::getEscrowState, 0, 3)
                .set(Secondhand::getEscrowState, 2)
                .set(Secondhand::getConfirmTime, LocalDateTime.now())
                .set(Secondhand::getOrderState, item.getStateBeforeRefund() != null ? item.getStateBeforeRefund() : 0));
        if (affected == 0 && !isAlreadyRefunded(id)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "状态已变更，请刷新重试");
        }
        // BUG-7修复: 退款后若商品回到在售则重建索引，否则移除索引
        indexSecondhandQuietly(getById(id));
        log.info("管理员强制退款: id={}, admin=system", id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminDeleteItem(String id, String operatorId) {
        Secondhand item = getById(id);
        // @TableLogic 使 getById 只命中未删除记录，已删除/不存在统一 NOT_FOUND（明确错误，非静默成功）
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手商品不存在或已删除");
        }
        // 在途担保交易拒绝删除: 托管中(0)/退款申请中(3)/纠纷中(4)
        // 终态可删除: null(未进入担保)/1(已放款)/2(已退款)
        if (item.getEscrowState() != null && java.util.Set.of(0, 3, 4).contains(item.getEscrowState())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "该商品存在在途担保交易（托管中/退款中/纠纷中），不能删除");
        }
        // CAS原子逻辑删除（@TableLogic: UPDATE deleted=1）
        boolean removed = remove(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Secondhand>()
                .eq(Secondhand::getId, id));
        if (!removed) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "删除失败，请刷新后重试");
        }
        // 同步清理 ES 索引（失败不影响主流程）
        deleteSecondhandQuietly(id);
        log.info("管理端删除二手商品: id={}, operator={}", id, operatorId);
    }

    // ==================== P2: ES搜索 ====================

    @Override
    public List<Secondhand> esSearch(String keyword, int schoolId, int page, int size) {
        if (esSearchService != null && esSearchService.isAvailable()) {
            return esSearchService.searchSecondhand(keyword, schoolId, page * size, size);
        }
        // ES不可用时降级到DB模糊查询
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(w -> w.like(Secondhand::getOrderTitle, keyword)
                .or().like(Secondhand::getOrderContent, keyword));
        if (schoolId > 0) wrapper.eq(Secondhand::getSchoolId, schoolId);
        wrapper.eq(Secondhand::getOrderState, 0);
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page + 1, size), wrapper).getRecords();
    }

    // ==================== P3: 智能定价建议 ====================

    @Override
    public java.util.Map<String, Object> getPriceSuggestion(String orderKind, int schoolId) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        if (orderKind != null && !orderKind.isBlank()) {
            wrapper.eq(Secondhand::getOrderKind, orderKind);
        }
        if (schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        // 已完成交易 (escrowState=1)
        wrapper.eq(Secondhand::getEscrowState, 1);
        wrapper.select(Secondhand::getOrderCost);
        java.util.List<Secondhand> sold = list(wrapper);

        java.util.Map<String, Object> suggestion = new java.util.HashMap<>();
        if (sold.isEmpty()) {
            suggestion.put("median", 0);
            suggestion.put("min", 0);
            suggestion.put("max", 0);
            suggestion.put("sampleSize", 0);
            suggestion.put("message", "暂无同分类成交数据");
            return suggestion;
        }

        java.util.List<java.math.BigDecimal> prices = sold.stream()
                .map(Secondhand::getOrderCost)
                .filter(java.util.Objects::nonNull)
                .sorted()
                .collect(java.util.stream.Collectors.toList());

        if (prices.isEmpty()) {
            suggestion.put("median", 0);
            suggestion.put("min", 0);
            suggestion.put("max", 0);
            suggestion.put("sampleSize", 0);
            return suggestion;
        }

        java.math.BigDecimal median = prices.get(prices.size() / 2);
        java.math.BigDecimal min = prices.get(0);
        java.math.BigDecimal max = prices.get(prices.size() - 1);

        suggestion.put("median", median.setScale(2, java.math.RoundingMode.HALF_UP));
        suggestion.put("min", min.setScale(2, java.math.RoundingMode.HALF_UP));
        suggestion.put("max", max.setScale(2, java.math.RoundingMode.HALF_UP));
        suggestion.put("sampleSize", prices.size());
        suggestion.put("suggestedRange", "¥" + min + " ~ ¥" + max);
        return suggestion;
    }

    // ==================== P3: 擦亮/重发 ====================

    @Override
    public boolean bumpItem(String itemId, String userId) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!userId.equals(item.getPublisherId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只能擦亮自己的商品");
        }
        if (item.getOrderState() != 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "只有在售商品可以擦亮");
        }
        // Redis 24h 冷却
        String cooldownKey = "feige:secondhand:bump:" + itemId;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(cooldownKey, String.valueOf(System.currentTimeMillis()),
                java.time.Duration.ofHours(24));
        if (acquired == null || !acquired) {
            // 冷却中
            return false;
        }
        // BUG-11修复: 刷新 updateTime — 列表(pageSecondhandWithPrice)与推荐(getRecommendations)排序键已对齐 updateTime，
        // 擦亮后商品实际靠前；DB 更新失败时归还冷却键，避免白扣 24h 冷却
        try {
            baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                    .eq(Secondhand::getId, itemId)
                    .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        } catch (Exception e) {
            try {
                redisTemplate.delete(cooldownKey);
            } catch (Exception delEx) {
                log.warn("擦亮失败归还冷却键失败: itemId={}, err={}", itemId, delEx.getMessage());
            }
            throw e;
        }
        // BUG-7修复: 擦亮后同步 ES 索引（排序权重字段 updateTime 变化）
        indexSecondhandQuietly(getById(itemId));
        log.info("商品擦亮成功: itemId={}, userId={}", itemId, userId);
        return true;
    }

    // ==================== P3: 个性化推荐 ====================

    @Override
    public List<Secondhand> getRecommendations(String userId, int schoolId, int size) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0); // 仅在售
        if (schoolId > 0) {
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        }
        // 冷启动策略: 按浏览量降序 + 最新时间（BUG-11修复: 次级排序键与列表一致改为 updateTime，
        // 擦亮商品可在推荐中实际靠前）
        wrapper.orderByDesc(Secondhand::getReadNum);
        wrapper.orderByDesc(Secondhand::getUpdateTime);
        // Bug #204: LIMIT 防止 SQL 注入 — safeSize 已通过 Math.min 限制为 1-50 的整数
        int safeSize = Math.min(Math.max(size, 1), 50);
        wrapper.last(true, "LIMIT " + safeSize);
        return list(wrapper);
    }

    // ==================== P3: 资金可视化 ====================

    @Override
    public Page<Secondhand> getSellerIncome(String sellerId, int page, int size) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getPublisherId, sellerId);
        wrapper.eq(Secondhand::getEscrowState, 1); // 已放款
        wrapper.orderByDesc(Secondhand::getConfirmTime);
        return page(new Page<>(page, size), wrapper);
    }

    @Override
    public Page<Secondhand> getBuyerSpending(String buyerId, int page, int size) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getApplicantId, buyerId);
        wrapper.in(Secondhand::getEscrowState, 1, 2); // 已放款或已退款
        wrapper.orderByDesc(Secondhand::getConfirmTime);
        return page(new Page<>(page, size), wrapper);
    }

    @Override
    public java.util.Map<String, Object> getEscrowFundSummary() {
        // 担保中金额 (escrowState=0)
        LambdaQueryWrapper<Secondhand> escrowWrapper = new LambdaQueryWrapper<>();
        escrowWrapper.eq(Secondhand::getEscrowState, 0);
        java.util.List<Secondhand> escrowItems = list(escrowWrapper);
        BigDecimal totalEscrow = escrowItems.stream()
                .map(Secondhand::getOrderCost)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // 退款中金额 (escrowState=3)
        LambdaQueryWrapper<Secondhand> refundWrapper = new LambdaQueryWrapper<>();
        refundWrapper.eq(Secondhand::getEscrowState, 3);
        java.util.List<Secondhand> refundItems = list(refundWrapper);
        BigDecimal totalRefundPending = refundItems.stream()
                .map(Secondhand::getOrderCost)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        java.util.Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("totalEscrow", totalEscrow.setScale(2, java.math.RoundingMode.HALF_UP));
        summary.put("escrowCount", escrowItems.size());
        summary.put("totalRefundPending", totalRefundPending.setScale(2, java.math.RoundingMode.HALF_UP));
        summary.put("refundPendingCount", refundItems.size());
        return summary;
    }

    // ==================== P3: 校园鱼塘 ====================

    @Override
    public List<java.util.Map<String, Object>> getFishtanks(String userId, int schoolId) {
        // P3 Pilot: 基于学校区域自动生成鱼塘
        // 查询该校有商品的宿舍楼/区域，聚合成鱼塘
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getSchoolId, schoolId);
        wrapper.eq(Secondhand::getOrderState, 0); // 在售
        wrapper.isNotNull(Secondhand::getSchoolAreaName);
        wrapper.select(Secondhand::getSchoolAreaName);
        java.util.List<Secondhand> items = list(wrapper);

        // 按区域分组计数
        java.util.Map<String, Integer> areaCount = new java.util.HashMap<>();
        for (Secondhand item : items) {
            String area = item.getSchoolAreaName();
            if (area != null && !area.isBlank()) {
                areaCount.merge(area, 1, Integer::sum);
            }
        }

        List<java.util.Map<String, Object>> fishtanks = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> entry : areaCount.entrySet()) {
            java.util.Map<String, Object> tank = new java.util.HashMap<>();
            tank.put("id", "tank_" + schoolId + "_" + entry.getKey().hashCode());
            tank.put("name", entry.getKey());
            tank.put("itemCount", entry.getValue());
            tank.put("type", "dormitory"); // 宿舍楼鱼塘
            fishtanks.add(tank);
        }
        // 添加全校鱼塘
        java.util.Map<String, Object> schoolTank = new java.util.HashMap<>();
        schoolTank.put("id", "tank_school_" + schoolId);
        schoolTank.put("name", "全校");
        schoolTank.put("itemCount", items.size());
        schoolTank.put("type", "school");
        fishtanks.add(0, schoolTank);

        return fishtanks;
    }

    @Override
    public Page<Secondhand> getFishtankItems(String fishtankId, int page, int size) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0);

        // 解析鱼塘ID: tank_school_{schoolId} 或 tank_{schoolId}_{areaHash}
        if (fishtankId.startsWith("tank_school_")) {
            int schoolId = Integer.parseInt(fishtankId.substring("tank_school_".length()));
            wrapper.eq(Secondhand::getSchoolId, schoolId);
        } else if (fishtankId.startsWith("tank_")) {
            // 宿舍楼鱼塘 — 需要反查区域名，这里简化为全校商品
            // 实际应通过 fishtankId -> areaName 映射查询
            String[] parts = fishtankId.split("_");
            if (parts.length >= 2) {
                try {
                    int schoolId = Integer.parseInt(parts[1]);
                    wrapper.eq(Secondhand::getSchoolId, schoolId);
                } catch (NumberFormatException ignored) {}
            }
        }
        wrapper.orderByDesc(Secondhand::getCreateTime);
        return page(new Page<>(page, size), wrapper);
    }

    // ==================== P3: 跑腿联动配送 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public java.util.Map<String, Object> createDeliveryOrder(String orderId, String userId, String deliveryAddress, java.math.BigDecimal deliveryFee) {
        Secondhand item = getById(orderId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!userId.equals(item.getApplicantId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有买家可以创建配送订单");
        }
        // P3 Pilot: 记录配送需求到 Redis，等待骑手接单
        // 实际实现应调用 errand 域的 TaskOrderService 创建跑腿订单
        String deliveryKey = "feige:secondhand:delivery:" + orderId;
        java.util.Map<String, Object> deliveryInfo = new java.util.HashMap<>();
        deliveryInfo.put("orderId", orderId);
        deliveryInfo.put("buyerId", userId);
        deliveryInfo.put("sellerId", item.getPublisherId());
        deliveryInfo.put("deliveryAddress", deliveryAddress);
        deliveryInfo.put("deliveryFee", deliveryFee);
        deliveryInfo.put("status", "pending"); // pending -> accepted -> delivered
        deliveryInfo.put("createTime", System.currentTimeMillis());

        try {
            redisTemplate.opsForValue().set(deliveryKey,
                    new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(deliveryInfo),
                    java.time.Duration.ofHours(2)); // 2小时未接单自动过期
        } catch (Exception e) {
            log.warn("创建配送订单缓存失败: orderId={}", orderId, e);
        }

        deliveryInfo.put("message", "配送需求已创建，等待骑手接单");
        log.info("二手配送订单创建: orderId={}, buyerId={}, fee={}", orderId, userId, deliveryFee);
        return deliveryInfo;
    }

    // ==================== P3: 自提点/验货 ====================

    @Override
    public List<java.util.Map<String, Object>> getPickupPoints(int schoolId) {
        // P3 Pilot: 返回预设自提点列表
        // 实际应从数据库/配置中读取
        List<java.util.Map<String, Object>> points = new java.util.ArrayList<>();

        String[][] defaultPoints = {
            {"菜鸟驿站", "快递服务中心", "08:00-22:00"},
            {"宿舍楼A栋大厅", "一楼前台", "24小时"},
            {"宿舍楼B栋大厅", "一楼前台", "24小时"},
            {"图书馆一楼", "东门入口", "07:00-23:00"},
            {"食堂门口", "主干道旁", "07:00-21:00"},
        };

        for (String[] p : defaultPoints) {
            java.util.Map<String, Object> point = new java.util.HashMap<>();
            point.put("id", "pickup_" + schoolId + "_" + p[0].hashCode());
            point.put("name", p[0]);
            point.put("location", p[1]);
            point.put("hours", p[2]);
            point.put("schoolId", schoolId);
            points.add(point);
        }
        return points;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setOrderPickupPoint(String orderId, String pickupPointId, String userId) {
        Secondhand item = getById(orderId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        // 买卖双方均可设置自提点
        if (!userId.equals(item.getApplicantId()) && !userId.equals(item.getPublisherId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有交易双方可以设置自提点");
        }
        // 将自提点ID写入 orderRemark 字段（复用现有字段）
        baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                .eq(Secondhand::getId, orderId)
                .set(Secondhand::getOrderRemark, "自提点:" + pickupPointId));
        log.info("设置自提点: orderId={}, pickupPointId={}, userId={}", orderId, pickupPointId, userId);
    }
}
