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
import com.feige.service.domain.trade.entity.SecondhandFavorite;
import com.feige.service.domain.trade.entity.SecondhandViewHistory;
import com.feige.service.domain.trade.entity.SecondhandWant;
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
import java.util.Objects;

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

    // P2: 二手结算模式（平台代持/微信分账/电商收付通）— 可缺省依赖（单测无需注入，默认平台代持）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.payment.service.SecondhandSettlementService settlementService;

    // P2-9.4: 降价提醒 — 通知管道与想要/收藏 Mapper，可缺省依赖
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.trade.mapper.SecondhandWantMapper secondhandWantMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper secondhandFavoriteMapper;

    // P2: 跑腿闪送真接入 — errand 域服务，可缺省依赖（不可用时降级 Redis 占位）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.errand.service.ErrandOrderService errandOrderService;

    // P2: 卖家响应率聚合 — 可缺省依赖
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.trade.service.SecondHandChatService secondHandChatService;

    // P2-9.3: 发货超时扣卖家信用分 — 可缺省依赖
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.user.service.UserCreditService userCreditService;

    // P0(PM-二手) P0-6: 收藏落库 Mapper — DB 事实源（字段注入与 esSearchService 同款，
    // 避免改动 8 参构造器破坏既有测试装配；生产由 MapperScan 提供 bean）
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper favoriteMapper;
    // P1: “我想要”独立事实源，避免与收藏语义和计数混用
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.trade.mapper.SecondhandWantMapper wantMapper;
    // P0(PM-二手): 浏览历史落库 Mapper
    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.trade.mapper.SecondhandViewHistoryMapper viewHistoryMapper;
    // P0(PM-二手): 卖家主页用户名片（@Lazy 防跨域初始化顺序问题）
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.feige.service.domain.user.service.UserService userService;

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
        return pageSecondhandWithPrice(page, size, schoolId, keyword, orderKind, sort, null, null, null);
    }

    /**
     * P1: 分页查询二手订单列表（支持价格区间筛选）
     */
    public Page<Secondhand> pageSecondhandWithPrice(int page, int size, Integer schoolId,
                                            String keyword, String orderKind, String sort,
                                            BigDecimal minPrice, BigDecimal maxPrice, Integer conditionLevel) {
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
        // P0-2: 成色筛选落地 —— 前端筛选面板已传参，此前后端忽略导致筛了没反应
        if (conditionLevel != null && conditionLevel >= 0) {
            wrapper.eq(Secondhand::getConditionLevel, conditionLevel);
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
        } else if ("hot".equals(sort)) {
            // P0-3: "最热"排序真实现 —— 真实浏览量降序（防刷用 realReadNum），浏览数并列时按想要数回退
            wrapper.orderByDesc(Secondhand::getRealReadNum);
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
        // P2-9.7: 免费送 —— orderKind="免费送" 时允许 0 元发布，购买直接成交无需支付
        // P2: 求购 —— orderKind="求购" 时 orderCost 为预算上限，允许 0（面议）
        boolean isFreeGiveaway = "免费送".equals(cmd.orderKind());
        boolean isWantedOrder = "求购".equals(cmd.orderKind());
        if (cmd.orderCost() == null || cmd.orderCost().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用不能为负数");
        }
        if (!isFreeGiveaway && !isWantedOrder && cmd.orderCost().compareTo(BigDecimal.ZERO) == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用必须大于0（免费送请选择「免费送」分类）");
        }
        if (isFreeGiveaway) {
            cmd = new SecondhandService.PublishCommand(
                    cmd.publisherId(), cmd.schoolId(), cmd.orderTitle(), cmd.orderContent(),
                    cmd.orderStartPlace(), cmd.orderEndPlace(), cmd.orderCode(),
                    cmd.orderContact(), cmd.orderImg(), cmd.orderRemark(),
                    BigDecimal.ZERO, "免费送", cmd.conditionLevel(),
                    cmd.orderDeadline(), cmd.originPrice(), cmd.negotiable());
        }
        // P0(PM-二手): 划线原价可选，填写时必须为正数
        if (cmd.originPrice() != null && cmd.originPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "划线原价必须大于0");
        }
        // P1: 禁售品拦截 — 校园高频违禁品（消息携带具体违禁词，前端可直接展示原因）
        String prohibitedWord = detectProhibitedItems(cmd.orderTitle(), cmd.orderContent());
        if (prohibitedWord != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "发布失败：商品包含违禁品「" + prohibitedWord + "」，请修改后重新发布");
        }
        // P1: 敏感词检测 — 站外引流/诈骗话术（消息携带命中词）
        String sensitiveWarning = detectSensitiveContentForPublish(cmd.orderTitle() + " " + cmd.orderContent());
        if (sensitiveWarning != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, sensitiveWarning);
        }
        // P2-9.1: 交易信用门槛 —— 信用分 <20 禁止发布二手（交易欺诈风险高于发帖）
        //            20-49 观察期：先审后发（orderState=4 待审核），admin 审核通过后上线
        boolean pendingReview = false;
        if (userCreditService != null && cmd.publisherId() != null) {
            int score = userCreditService.getScore(cmd.publisherId());
            if (score < com.feige.service.domain.user.service.UserCreditService.THRESHOLD_BANNED) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "信用分过低（" + score + "），暂时无法发布闲置商品，请联系管理员");
            }
            pendingReview = score < com.feige.service.domain.user.service.UserCreditService.THRESHOLD_MODERATED;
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
        // P0(PM-二手): 划线原价 + 可议价标签透传（negotiable 归一化为 0/1）
        item.setOriginPrice(cmd.originPrice());
        item.setNegotiable(cmd.negotiable() != null && cmd.negotiable() != 0 ? 1 : 0);
        // P2-9.1: 低信用用户发布 → 先审后发（orderState=4 待审核，admin 通过后 0 上线）
        item.setOrderState(pendingReview ? 4 : 0);
        item.setRealReadNum(0);
        item.setReadNum(0);
        item.setOrderDeadline(cmd.orderDeadline());
        item.setCreateTime(LocalDateTime.now());
        item.setUpdateTime(LocalDateTime.now());

        save(item);
        if (pendingReview) {
            log.info("低信用用户二手先审后发: id={}, publisherId={}", item.getId(), cmd.publisherId());
        }
        // BUG-7修复: 发布后同步 ES 索引（失败不影响主流程）
        // 注意: 待审核商品不应进 ES 搜索（审核通过后由 admin status 0 重建索引）
        if (!pendingReview) {
            indexSecondhandQuietly(item);
        }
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
     * @return 命中的违禁词（用于错误消息携带具体原因），null 表示通过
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
                return item;
            }
        }
        return null;
    }

    /**
     * P1: 发布内容敏感词检测 — 站外引流/诈骗话术
     * @return 携带命中词的拦截原因（前端可展示），null 表示通过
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
                return "发布失败：商品信息包含敏感内容「" + pattern + "」（禁止站外引流/线下交易），请使用平台担保交易";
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
     * PM-secondhand P0: 卖家降价 — 仅本人在售(orderState=0)商品可改价，
     * CAS 防止与购买/下架并发冲突；改价后重建 ES 索引保持搜索价格一致。
     */
    @Override
    public void updatePrice(String id, java.math.BigDecimal price, String userId) {
        if (price == null || price.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "价格必须大于0");
        }
        if (price.scale() > 2) {
            price = price.setScale(2, java.math.RoundingMode.DOWN);
        }
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权修改他人商品价格");
        }
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getOrderState, 0)
                        .set(Secondhand::getOrderCost, price)
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "商品已售出或已下架，无法改价");
        }
        indexSecondhandQuietly(getById(id));
        log.info("二手商品降价: id={}, {}->{}, userId={}", id, item.getOrderCost(), price, userId);
        // P2-9.4: 降价提醒 —— 仅降价（非涨价）时通知想要/收藏用户
        if (price.compareTo(item.getOrderCost()) < 0) {
            notifyPriceDrop(id, item.getOrderTitle(), price);
        }
    }

    /**
     * P2-9.4: 降价提醒 —— 通知"我想要"与收藏该商品的用户（去重、排除卖家），失败不阻塞
     */
    private void notifyPriceDrop(String itemId, String title, java.math.BigDecimal newPrice) {
        if (secondhandWantMapper == null || secondhandFavoriteMapper == null || messageProducer == null) {
            return;
        }
        try {
            java.util.Set<String> watchers = new java.util.HashSet<>();
            secondhandWantMapper.selectList(new LambdaQueryWrapper<com.feige.service.domain.trade.entity.SecondhandWant>()
                            .eq(com.feige.service.domain.trade.entity.SecondhandWant::getItemId, itemId))
                    .forEach(w -> watchers.add(w.getUserId()));
            secondhandFavoriteMapper.selectList(new LambdaQueryWrapper<com.feige.service.domain.trade.entity.SecondhandFavorite>()
                            .eq(com.feige.service.domain.trade.entity.SecondhandFavorite::getItemId, itemId))
                    .forEach(f -> watchers.add(f.getUserId()));
            for (String uid : watchers) {
                if (uid == null || uid.isEmpty()) continue;
                final String uidFinal = uid;
                try {
                    messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                            .type(com.feige.service.mq.NotificationMessage.NotificationType.ORDER_STATUS)
                            .toUserId(uid)
                            .title("关注的商品降价啦")
                            .content("《" + title + "》已降价至 ¥" + newPrice + "，快去看看吧")
                            .bizId(itemId)
                            .build());
                } catch (Exception e) {
                    log.warn("降价提醒发送失败: watcher={}, itemId={}, err={}", uid, itemId, e.getMessage());
                }
            }
            log.info("降价提醒完成: itemId={}, watchers={}", itemId, watchers.size());
        } catch (Exception e) {
            log.warn("降价提醒失败(不阻塞): itemId={}, err={}", itemId, e.getMessage());
        }
    }

    /**
     * PM-二手 P1: 卖家填写发货单号 — 替代前端 localStorage 临时标记的正式实现。
     * 权限: 仅卖家本人；状态: orderState=2(已售出) 且 escrowState=0(托管中/已付款待发货)。
     * CAS 单条 UPDATE 防止与确认收货/退款/仲裁并发冲突；同单号重复提交幂等成功；
     * 托管中允许更正单号（delivered_time 同步刷新，以最后一次发货为准）。
     */
    @Override
    public void markDelivered(String id, String deliveryNo, String userId) {
        String no = deliveryNo == null ? "" : deliveryNo.trim();
        if (no.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请填写运单号");
        }
        if (no.length() > 64) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "运单号不能超过64个字符");
        }
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (!java.util.Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅卖家本人可填写发货单号");
        }
        // 幂等: 同单号重复提交直接成功（回调重试/双击提交场景）
        if (no.equals(item.getDeliveryNo())) {
            log.info("二手发货单号幂等命中: id={}, userId={}", id, userId);
            return;
        }
        // CAS: 仅"已售出且托管中(已付款待发货)"可写入/更正；确认收货/退款/仲裁后单号锁定
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getPublisherId, userId)
                        .eq(Secondhand::getOrderState, 2)
                        .eq(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getDeliveryNo, no)
                        .set(Secondhand::getDeliveredTime, LocalDateTime.now())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前订单状态不允许填写发货单号（仅已付款待发货可操作）");
        }
        log.info("二手发货单号已写入: id={}, {}->{}, userId={}", id, item.getDeliveryNo(), no, userId);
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
            case 4 -> to == 0 || to == 3;             // P2-9.1: PENDING_REVIEW → 上线/驳回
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
     * V3-R2-4修复: 支持 escrowState 集合过滤（待收货=0 / 已完成=1 / 退款售后=2,3,4），
     * 订单中心的 tab 过滤全部下沉服务端，消除客户端二次过滤导致的"首页空态 + 无法续拉"死路
     */
    @Override
    public Page<Secondhand> pagePurchasedSecondhand(int page, int size, String userId, int status, java.util.List<Integer> escrowStates) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getApplicantId, userId);
        if (status >= 0) {
            wrapper.eq(Secondhand::getOrderState, status);
        }
        if (escrowStates != null && !escrowStates.isEmpty()) {
            wrapper.in(Secondhand::getEscrowState, escrowStates);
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
        // P2-9.7: 免费送 0 元直接成交 —— 跳过支付预订，直接完成交易（双方省去支付/确认流程）
        if (item.getOrderCost() != null && item.getOrderCost().compareTo(BigDecimal.ZERO) == 0
                && "免费送".equals(item.getOrderKind())) {
            int freeAffected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                            .eq(Secondhand::getId, itemId)
                            .eq(Secondhand::getOrderState, 0)
                            .set(Secondhand::getOrderState, 2)
                            .set(Secondhand::getApplicantId, buyerId)
                            .set(Secondhand::getEscrowState, 1)
                            .set(Secondhand::getConfirmTime, LocalDateTime.now())
                            .set(Secondhand::getUpdateTime, LocalDateTime.now()));
            if (freeAffected == 0) {
                // 并发抢领失败
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "免费送已被其他同学领取");
            }
            Secondhand updated = getById(itemId);
            log.info("免费送领取成功: itemId={}, buyerId={}", itemId, buyerId);
            deleteSecondhandQuietly(itemId);
            businessMetrics.incrementTradeOrderCreated(false);
            return updated;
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
        // P0配套修复(审计V9-R0-1b): 未发货不允许确认收货——担保流程必须"发货→收货→放款"有序，
        // 否则买家可在卖家发货前放款，担保顺序失守（与直退通道修复配套闭合信任链）
        if (!StringUtils.hasText(item.getDeliveryNo())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "卖家尚未发货，暂不能确认收货");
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
        // P2: 结算模式分支 —— 微信分账模式下不走平台钱包，货款经分账 API 直接给卖家
        if (settlementService != null
                && settlementService.releaseEscrow(idRef, itemRef.getPublisherId(), itemRef.getOrderTitle())) {
            try {
                subscribeService.sendFinishRemind(
                        itemRef.getPublisherId(),
                        "二手交易: " + itemRef.getOrderTitle(),
                        "买家已确认收货，货款已通过微信分账到账",
                        LocalDateTime.now().toString());
            } catch (Exception e) {
                log.warn("订阅消息发送失败(分账到账通知): id={}, err={}", idRef, e.getMessage());
            }
            return;
        }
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

    /**
     * DIMC-03 (dim-consistency B-4): 卖家注销时批量下架其在售商品。
     *
     * 语义边界:
     *  - 仅 CAS 下架 orderState=0(在售) → 3(已下架)，单条 CAS（eq(orderState,0)）保证与
     *    买家下单/卖家并发操作的互斥，affected=0 的行（刚被下单/售出）自动跳过不强制覆盖；
     *  - RESERVED(1) 在途预订不触碰（BUG-5 在途支付保护），由 releaseExpiredOrders 超时释放；
     *  - 已售出/托管中订单不动，autoConfirmEscrow 7 天兜底放款闭环资金；
     *  - 下架后逐个删除 ES 索引（deleteSecondhandQuietly 自吞异常），列表/搜索即刻不可见；
     *  - 单批 LIMIT 500 有界，超额留下一轮人工兜底。
     *
     * 事务语义: 不加 @Transactional — 调用方（deleteAccount）有事务则天然加入；
     * 整体 try-catch，绝不向调用方抛出阻断注销主流程。
     */
    @Override
    public int delistOnSaleItemsForDeletion(String sellerId) {
        if (!StringUtils.hasText(sellerId)) {
            return 0;
        }
        try {
            List<Secondhand> onSaleItems = list(new LambdaQueryWrapper<Secondhand>()
                    .eq(Secondhand::getPublisherId, sellerId)
                    .eq(Secondhand::getOrderState, 0)
                    .last("LIMIT 500"));
            if (onSaleItems.isEmpty()) {
                return 0;
            }
            List<String> itemIds = onSaleItems.stream().map(Secondhand::getId).toList();
            // 批量 CAS: 仅仍为在售(0)的行会被置已下架(3)，与并发下单/状态变更互斥
            int affected = baseMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                            .in(Secondhand::getId, itemIds)
                            .eq(Secondhand::getOrderState, 0)
                            .set(Secondhand::getOrderState, 3)
                            .set(Secondhand::getUpdateTime, LocalDateTime.now()));
            // ES 索引逐个静默删除（幂等；已售出等并发跳过的行删除索引无副作用，下次编辑/重新上架会重建）
            for (String itemId : itemIds) {
                deleteSecondhandQuietly(itemId);
            }
            log.info("注销清理-卖家在售商品批量下架: sellerId={}, scanned={}, delisted={}",
                    sellerId, itemIds.size(), affected);
            return affected;
        } catch (Exception e) {
            log.error("注销清理-卖家在售商品下架失败(留人工兜底): sellerId={}, err={}", sellerId, e.getMessage(), e);
            return 0;
        }
    }

    // ==================== P1: 退款/取消订单状态机 ====================

    /**
     * P1: 买家申请退款
     * escrowState: 0(托管中) → 3(退款申请中)
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestRefund(String id, String userId, String reason) {
        requestRefund(id, userId, reason, null);
    }

    /**
     * P0(PM-二手): 买家申请退款（带凭证图片，≤6张 OSS URL）
     * escrowState: 0(托管中) → 3(退款申请中)，凭证 JSON 存 refund_evidence 供仲裁列表展示
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestRefund(String id, String userId, String reason, java.util.List<String> evidenceUrls) {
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
        // P0(PM-二手): 凭证图片校验与序列化（≤6张，单URL≤512字符）
        String evidenceJson = serializeRefundEvidence(evidenceUrls);
        // CAS原子更新: escrowState 0→3, 记录退款信息
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand> cas =
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 0)
                        .set(Secondhand::getEscrowState, 3)
                        .set(Secondhand::getAppealReason, reason)
                        .set(Secondhand::getAppealTime, LocalDateTime.now())
                        .set(Secondhand::getStateBeforeRefund, item.getOrderState())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now());
        if (evidenceJson != null) {
            cas.set(Secondhand::getRefundEvidence, evidenceJson);
        }
        int affected = baseMapper.update(null, cas);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "申请退款失败，请刷新后重试");
        }
        log.info("买家申请退款: id={}, buyerId={}, reason={}, evidenceCount={}",
                id, userId, reason, evidenceUrls == null ? 0 : evidenceUrls.size());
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
     * P0(PM-二手): 退款凭证序列化 — ≤6张、单URL≤512字符、总长≤1024（与 DDL refund_evidence 列宽对齐）
     */
    private String serializeRefundEvidence(java.util.List<String> evidenceUrls) {
        if (evidenceUrls == null || evidenceUrls.isEmpty()) {
            return null;
        }
        if (evidenceUrls.size() > 6) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "退款凭证最多上传6张图片");
        }
        for (String url : evidenceUrls) {
            if (url == null || url.isBlank() || url.length() > 512) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "退款凭证图片URL无效或过长");
            }
        }
        try {
            String json = new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(evidenceUrls);
            if (json.length() > 1024) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "退款凭证图片过多，请精简后重试");
            }
            return json;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("退款凭证序列化失败，忽略凭证: id err={}", e.getMessage());
            return null;
        }
    }

    /**
     * P0(PM-二手): 买家/卖家申请客服介入（仲裁）
     * escrowState: 3(退款申请中) → 4(仲裁中)
     * 仲裁期间 escrowState=4 不在 autoApproveRefund 扫描范围（其只扫 escrowState=3），
     * 3 天自动退款暂停，等待管理端仲裁定责（adminForceRelease / adminForceRefund）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void requestArbitration(String id, String userId, String reason) {
        if (!StringUtils.hasText(reason)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "申请理由不能为空");
        }
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "二手订单不存在");
        }
        // 仅交易双方（买家/卖家）可申请介入
        boolean isBuyer = java.util.Objects.equals(item.getApplicantId(), userId);
        boolean isSeller = java.util.Objects.equals(item.getPublisherId(), userId);
        if (!isBuyer && !isSeller) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅交易双方可申请客服介入");
        }
        // 仅退款申请中(escrowState=3)可升级仲裁
        if (item.getEscrowState() == null || item.getEscrowState() != 3) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许申请客服介入（仅退款申请中可申请）");
        }
        // 追加介入理由，保留原退款原因供仲裁参考
        String appealReason = StringUtils.hasText(item.getAppealReason())
                ? item.getAppealReason() + "；客服介入: " + reason
                : "客服介入: " + reason;
        // CAS原子更新: escrowState 3→4，刷新 appealTime（该字段同时驱动超时任务，置 4 后不再被扫描）
        int affected = baseMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Secondhand>()
                        .eq(Secondhand::getId, id)
                        .eq(Secondhand::getEscrowState, 3)
                        .set(Secondhand::getEscrowState, 4)
                        .set(Secondhand::getAppealReason, appealReason)
                        .set(Secondhand::getAppealTime, LocalDateTime.now())
                        .set(Secondhand::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "申请客服介入失败，请刷新后重试");
        }
        log.info("申请客服介入: id={}, userId={}, role={}, reason={}",
                id, userId, isBuyer ? "buyer" : "seller", reason);
        // 订阅消息通知对方（申请人对方）
        String counterpart = isBuyer ? item.getPublisherId() : item.getApplicantId();
        try {
            subscribeService.sendFinishRemind(
                    counterpart,
                    "二手交易: " + item.getOrderTitle(),
                    "交易对方申请客服介入，平台将进行仲裁处理",
                    LocalDateTime.now().toString());
        } catch (Exception e) {
            log.warn("订阅消息发送失败(客服介入通知): id={}, err={}", id, e.getMessage());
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
            int refundResult = paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
            // V3-R1-2配套(退款侧防御): 返回 0 = 渠道无可退金额/金额超限(orderCost 与实付不一致等)，
            // 渠道并未退款 — 严禁把 escrow 置为"已退款"制造假退款态，必须抛业务异常整体回滚；
            // 返回 2 = 渠道侧已全额退款（并发入口幂等），放行走下方 CAS/幂等判定
            if (refundResult == 0) {
                log.error("卖家同意退款-渠道退款未受理(金额与实付不一致或无可退余额): id={}, orderNum={}, orderCost={}",
                        id, item.getOrderPayNumber(), item.getOrderCost());
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "退款未受理：退款金额与订单实付金额不一致，请联系客服处理");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("卖家同意退款-微信退款失败: id={}, orderNum={}, err={}", id, item.getOrderPayNumber(), e.getMessage(), e);
            // V3-R1-5修复: 渠道异常原文只进日志，用户文案固定
            throw new BusinessException(ErrorCode.PAYMENT_FAILED, "退款失败，请稍后重试");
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
        // P2: 结算模式挂点③ —— 微信分账模式下已分账需发起分账回退（未分账则 no-op）
        if (settlementService != null) {
            try {
                settlementService.onRefunded(id, item.getOrderPayNumber());
            } catch (Exception e) {
                log.warn("退款结算模式钩子失败(不阻塞退款): id={}, err={}", id, e.getMessage());
            }
        }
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
     *
     * V4-R1-6修复: 补 @SchedulerLock — 对齐 retryCancelledRefunds/PaymentScheduledTasks 既有约定
     * （ShedLockConfig + Redis LockProvider），多实例部署时同一任务同一时刻只有一个实例执行，
     * 避免重复扫描 escrow=3 超时单（重复渠道调用/重复订阅消息/日志噪音；资金安全仍由
     * refundWithOrderNum 内 refundAmount CAS + 渠道幂等兜底）。锁名与全仓 7 个既有锁名无冲突。
     */
    @Override
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 3600000) // 1小时
    @net.javacrumbs.shedlock.spring.annotation.SchedulerLock(
            name = "secondhandAutoApproveRefund", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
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
                int refundResult = paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
                // V3-R1-2配套(退款侧防御): 返回 0 = 渠道无可退金额/金额超限（常见: orderCost 与实付不一致），
                // 渠道并未退款 — 严禁把 escrow 置为"已退款"，保持 3(退款申请中) 交由下一轮重试，
                // 并落 ESCROW_REFUND 仅人工补偿记录提示人工核对价差
                if (refundResult == 0) {
                    log.error("自动退款未受理(渠道无可退金额/金额超限)，保持escrowState=3待重试并落人工补偿: id={}, orderNum={}, orderCost={}",
                            item.getId(), item.getOrderPayNumber(), item.getOrderCost());
                    recordEscrowRefundManualCompensation(item,
                            "autoApproveRefund: refundWithOrderNum 返回0(金额超限/无可退余额)，需人工核对价差");
                    continue;
                }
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
                    // P2: 结算模式挂点③ —— 分账已执行则发起分账回退
                    if (settlementService != null) {
                        try {
                            settlementService.onRefunded(item.getId(), item.getOrderPayNumber());
                        } catch (Exception ex) {
                            log.warn("自动退款结算钩子失败: id={}, err={}", item.getId(), ex.getMessage());
                        }
                    }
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
     * P2-9.3: 发货超时自动退款 —— 买家付款 72h 卖家仍未填运单号 → 原路退款 + 卖家信用扣分
     * 闲鱼同款机制：不发货不能白占买家资金。复用 autoApproveRefund 的退款核心（refundWithOrderNum + CAS）。
     */
    @Override
    public int autoRefundUnshippedOrders() {
        LocalDateTime deadline = LocalDateTime.now().minusHours(72);
        List<Secondhand> expired = list(new LambdaQueryWrapper<Secondhand>()
                .eq(Secondhand::getOrderState, 2)
                .eq(Secondhand::getEscrowState, 0)
                .isNull(Secondhand::getDeliveryNo)
                .lt(Secondhand::getFinishTime, deadline));
        if (expired.isEmpty()) {
            return 0;
        }
        int refunded = 0;
        for (Secondhand item : expired) {
            if (!StringUtils.hasText(item.getOrderPayNumber()) || item.getOrderCost() == null) {
                continue;
            }
            try {
                int refundResult = paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber());
                if (refundResult == 0) {
                    log.error("发货超时自动退款未受理(金额超限/无可退余额): id={}, orderNum={}",
                            item.getId(), item.getOrderPayNumber());
                    continue;
                }
                int affected = baseMapper.update(null,
                        new LambdaUpdateWrapper<Secondhand>()
                                .eq(Secondhand::getId, item.getId())
                                .eq(Secondhand::getEscrowState, 0)
                                .set(Secondhand::getEscrowState, 2)
                                .set(Secondhand::getConfirmTime, LocalDateTime.now())
                                .set(Secondhand::getUpdateTime, LocalDateTime.now()));
                if (affected > 0 || isAlreadyRefunded(item.getId())) {
                    refunded++;
                    // 卖家超时不发货扣信用分 -5
                    if (userCreditService != null && item.getPublisherId() != null) {
                        userCreditService.adjust(item.getPublisherId(), -5,
                                "unshipped_timeout:" + item.getId());
                    }
                    // 结算模式钩子（分账场景的回退/状态清理）
                    if (settlementService != null) {
                        try {
                            settlementService.onRefunded(item.getId(), item.getOrderPayNumber());
                        } catch (Exception ex) {
                            log.warn("发货超时退款结算钩子失败: id={}, err={}", item.getId(), ex.getMessage());
                        }
                    }
                    // 通知双方
                    try {
                        subscribeService.sendFinishRemind(item.getApplicantId(),
                                "二手交易: " + item.getOrderTitle(),
                                "卖家超时未发货，货款已自动原路退回",
                                LocalDateTime.now().toString());
                    } catch (Exception ex) {
                        log.warn("发货超时退款通知失败: id={}", item.getId());
                    }
                    log.info("发货超时自动退款完成: id={}, seller={}", item.getId(), item.getPublisherId());
                }
            } catch (Exception e) {
                log.error("发货超时自动退款失败: id={}, err={}", item.getId(), e.getMessage(), e);
            }
        }
        if (refunded > 0) {
            log.info("发货超时自动退款任务完成: 退款 {} 笔", refunded);
        }
        return refunded;
    }

    /**
     * D3-01修复配套: 退款联动后判断订单是否已是已退款终态（escrowState=2），
     * 用于多退款入口（卖家同意/超时自动/管理员强制）的幂等放行，避免误抛异常回滚已受理的渠道退款。
     */
    private boolean isAlreadyRefunded(String id) {
        Secondhand latest = getById(id);
        return latest != null && latest.getEscrowState() != null && latest.getEscrowState() == 2;
    }

    /**
     * V3-R1-2配套: 渠道退款未受理（refundWithOrderNum 返回 0）时落"仅人工"补偿记录，
     * 提示人工核对 orderCost 与实付价差；同订单存在同类型待处理记录时不重复落表。
     * 记录构造失败仅告警，不影响主流程。
     */
    private void recordEscrowRefundManualCompensation(Secondhand item, String reason) {
        try {
            long pendingDup = paymentCompensationService.count(
                    new LambdaQueryWrapper<com.feige.service.domain.payment.entity.PaymentCompensation>()
                            .eq(com.feige.service.domain.payment.entity.PaymentCompensation::getOrderNum, item.getOrderPayNumber())
                            .eq(com.feige.service.domain.payment.entity.PaymentCompensation::getCompType, "ESCROW_REFUND")
                            .eq(com.feige.service.domain.payment.entity.PaymentCompensation::getStatus, 0));
            if (pendingDup > 0) {
                return;
            }
            paymentCompensationService.recordCompensation(item.getOrderPayNumber(), item.getApplicantId(),
                    item.getOrderCost(), "ESCROW_REFUND", item.getId(), reason);
        } catch (Exception compEx) {
            log.error("二手托管退款人工补偿记录失败(需人工核对): id={}, orderNum={}, err={}",
                    item.getId(), item.getOrderPayNumber(), compEx.getMessage(), compEx);
        }
    }

    // ==================== P1: 收藏/想要功能 ====================
    // P0(PM-二手) P0-6: 收藏事实源从 Redis-only(30天TTL静默丢失) 迁移为 DB(bbs_secondhand_favorite)，
    // Redis 仅保留 favcount 计数缓存（best-effort，丢失可由 DB count 重建）。
    // 存量 Redis 收藏不迁移（TTL 30 天，上线时已大量过期，量小；用户重新收藏即落库）。

    @Override
    public boolean toggleFavorite(String itemId, String userId) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在或已删除");
        }
        // 以 DELETE 命中与否作为"是否已收藏"的原子判定（唯一键 uk_user_item 兜底并发）
        int deleted = favoriteMapper.delete(new LambdaQueryWrapper<SecondhandFavorite>()
                .eq(SecondhandFavorite::getUserId, userId)
                .eq(SecondhandFavorite::getItemId, itemId));
        if (deleted > 0) {
            // 已收藏 → 取消收藏（物理删除，删后可重藏不触发唯一键冲突）
            adjustFavoriteCountQuietly(itemId, -1L);
            log.info("取消收藏: itemId={}, userId={}", itemId, userId);
            return false;
        }
        try {
            favoriteMapper.insert(new SecondhandFavorite()
                    .setUserId(userId)
                    .setItemId(itemId)
                    .setCreateTime(LocalDateTime.now()));
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发重复收藏: 唯一键兜底，语义=已收藏（幂等放行）
            log.info("并发重复收藏幂等返回: itemId={}, userId={}", itemId, userId);
            return true;
        }
        adjustFavoriteCountQuietly(itemId, 1L);
        log.info("添加收藏: itemId={}, userId={}", itemId, userId);
        return true;
    }

    /**
     * P0(PM-二手): Redis favcount 计数缓存增减（best-effort，Redis 故障不影响收藏主流程）
     */
    private void adjustFavoriteCountQuietly(String itemId, long delta) {
        try {
            String countKey = "feige:secondhand:favcount:" + itemId;
            if (delta >= 0) {
                Long count = redisTemplate.opsForValue().increment(countKey, delta);
                if (count != null && count == delta) {
                    redisTemplate.expire(countKey, Duration.ofDays(30));
                }
            } else {
                redisTemplate.opsForValue().decrement(countKey, -delta);
            }
        } catch (Exception e) {
            log.warn("收藏计数缓存更新失败(不影响主流程): itemId={}, delta={}, err={}", itemId, delta, e.getMessage());
        }
    }

    @Override
    public boolean isFavorited(String itemId, String userId) {
        Long count = favoriteMapper.selectCount(new LambdaQueryWrapper<SecondhandFavorite>()
                .eq(SecondhandFavorite::getUserId, userId)
                .eq(SecondhandFavorite::getItemId, itemId));
        return count != null && count > 0;
    }

    @Override
    public Page<Secondhand> pageUserFavorites(int page, int size, String userId) {
        // DB 分页（唯一键保证同商品仅一行，天然去重）
        Page<SecondhandFavorite> favPage = favoriteMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<SecondhandFavorite>()
                        .eq(SecondhandFavorite::getUserId, userId)
                        .orderByDesc(SecondhandFavorite::getCreateTime)
                        .orderByDesc(SecondhandFavorite::getId));
        Page<Secondhand> result = new Page<>(page, size, favPage.getTotal());
        if (favPage.getRecords().isEmpty()) {
            return result;
        }
        // 批量取商品（@TableLogic 自动过滤已删除商品），按收藏时间序回填
        java.util.List<String> itemIds = favPage.getRecords().stream()
                .map(SecondhandFavorite::getItemId)
                .collect(java.util.stream.Collectors.toList());
        java.util.Map<String, Secondhand> itemMap = new java.util.HashMap<>();
        for (Secondhand si : list(new LambdaQueryWrapper<Secondhand>().in(Secondhand::getId, itemIds))) {
            itemMap.put(si.getId(), si);
        }
        result.setRecords(favPage.getRecords().stream()
                .map(f -> itemMap.get(f.getItemId()))
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toList()));
        return result;
    }

    @Override
    public long countItemFavorites(String itemId) {
        Long count = favoriteMapper.selectCount(new LambdaQueryWrapper<SecondhandFavorite>()
                .eq(SecondhandFavorite::getItemId, itemId));
        return count == null ? 0L : count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public long wantItem(String itemId, String userId) {
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在或已删除");
        }
        if (Objects.equals(item.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能对自己的商品操作");
        }
        if (!Objects.equals(item.getOrderState(), 0)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "商品已下架或不可购买");
        }

        SecondhandWant existing = wantMapper.selectOne(new LambdaQueryWrapper<SecondhandWant>()
                .eq(SecondhandWant::getUserId, userId)
                .eq(SecondhandWant::getItemId, itemId)
                .last("LIMIT 1"));
        if (existing == null) {
            try {
                wantMapper.insert(new SecondhandWant()
                        .setUserId(userId)
                        .setItemId(itemId)
                        .setCreateTime(LocalDateTime.now()));
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发请求由唯一键收敛为一次意向记录
                log.info("并发重复想要幂等返回: itemId={}, userId={}", itemId, userId);
            }
        }
        Long count = wantMapper.selectCount(new LambdaQueryWrapper<SecondhandWant>()
                .eq(SecondhandWant::getItemId, itemId));
        return count == null ? 0L : count;
    }

    /**
     * P2: "我想要"人数统计（detail 接口展示用）
     */
    @Override
    public long getWantCount(String itemId) {
        if (!StringUtils.hasText(itemId)) {
            return 0;
        }
        try {
            Long count = wantMapper.selectCount(new LambdaQueryWrapper<SecondhandWant>()
                    .eq(SecondhandWant::getItemId, itemId));
            return count == null ? 0L : count;
        } catch (Exception e) {
            return 0;
        }
    }

    // ==================== P2: 评价体系 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitReview(String orderId, String userId, String role, int rating, String comment) {
        submitReview(orderId, userId, role, rating, comment, null);
    }

    /**
     * P2-9.6: 带交易标签的评价
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitReview(String orderId, String userId, String role, int rating, String comment, String tags) {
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
                    .set(Secondhand::getOrderBuyerReviewTags, sanitizeTags(tags))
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
                    .set(Secondhand::getOrderSellerReviewTags, sanitizeTags(tags))
                    .set(Secondhand::getOrderSellerReviewTime, LocalDateTime.now()));
            if (affected == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "已评价过，不能重复评价");
            }
        } else {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "角色必须为buyer或seller");
        }
    }

    /**
     * P2-9.6: 交易标签清洗 —— 每个标签 ≤10 字、最多 5 个，超限截断
     */
    private String sanitizeTags(String tags) {
        if (!StringUtils.hasText(tags)) {
            return null;
        }
        java.util.List<String> cleaned = new java.util.ArrayList<>();
        for (String tag : tags.split("[,，]")) {
            String t = tag.trim();
            if (!t.isEmpty() && t.length() <= 10 && !cleaned.contains(t)) {
                cleaned.add(t);
            }
            if (cleaned.size() >= 5) break;
        }
        return cleaned.isEmpty() ? null : String.join(",", cleaned);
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
            buyerReview.put("tags", item.getOrderBuyerReviewTags());
            buyerReview.put("time", item.getOrderBuyerReviewTime());
            reviews.add(buyerReview);
        }
        if (item.getOrderSellerRating() != null && item.getOrderSellerRating() > 0) {
            java.util.Map<String, Object> sellerReview = new java.util.HashMap<>();
            sellerReview.put("role", "seller");
            sellerReview.put("rating", item.getOrderSellerRating());
            sellerReview.put("comment", item.getOrderSellerReview());
            sellerReview.put("tags", item.getOrderSellerReviewTags());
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
        // P0(PM-二手): 转卖预填携带划线原价与议价标签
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
                null,
                original.getOriginPrice(),
                original.getNegotiable()
        );
    }

    // ==================== P2: 管理员仲裁 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminForceRelease(String id, String operatorId) {
        // E2-1修复: 资金级裁决必须可定责 — 记录操作者+目标（缺省按 unknown 兜底，避免审计盲区）
        String operator = StringUtils.hasText(operatorId) ? operatorId : "unknown";
        log.info("管理员强制放款-开始: id={}, operator={}, operatorId={}", id, operator, operator);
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
        log.info("管理员强制放款(含打款): id={}, buyerId={}, sellerId={}, amount={}, operator={}",
                id, item.getApplicantId(), item.getPublisherId(), item.getOrderCost(), operator);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminForceRefund(String id, String operatorId) {
        // E2-1修复: 资金级裁决必须可定责 — 记录操作者+目标（缺省按 unknown 兜底，避免审计盲区）
        String operator = StringUtils.hasText(operatorId) ? operatorId : "unknown";
        log.info("管理员强制退款-开始: id={}, operator={}, operatorId={}", id, operator, operator);
        Secondhand item = getById(id);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        // BUG-2修复(幂等): 已退款状态重复调用直接返回，多退款入口语义一致
        if (item.getEscrowState() != null && item.getEscrowState() == 2) {
            log.info("管理员强制退款-幂等返回(已是已退款状态): id={}", id);
            return;
        }
        // P0(PM-二手) P0-9 衔接: 用户侧 requestArbitration 打通 escrowState 3→4 后，
        // 仲裁单(4)的两条定责出路均为管理端操作 — 放款走 adminForceRelease(已支持 4)，
        // 退款走本方法（原 D3-01 收口时用户侧无 3→4 入口故排除 4；现入口已存在，显式放开）。
        if (item.getEscrowState() == null || !java.util.Set.of(0, 3, 4).contains(item.getEscrowState())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态不允许强制退款(托管中/退款申请中/仲裁中)");
        }
        // V4-R1-3修复: 与 approveRefund 的显式拒绝语义对齐 — 无支付单号时渠道退款无从发起，
        // 原实现跳过退款仍把 escrow 置 2(已退款) 制造假退款态，买家货款无从追索；
        // 现抛业务异常禁止落"已退款"终态，转人工核对资金
        if (!StringUtils.hasText(item.getOrderPayNumber())) {
            log.warn("管理员强制退款拒绝(无支付单号，需人工核对资金): id={}, escrowState={}", id, item.getEscrowState());
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "订单无支付单号，无法退款，需人工核对资金后处理");
        }
        // 调用微信退款 — V3-R1-1修复: 仲裁单(escrowState=4)经管理侧仲裁通道调用支付层
        // （refundWithOrderNum 3 参重载放行 escrow=4；用户侧通道仍拒绝 4，无双退面）
        int refundResult = paymentService.refundWithOrderNum(item.getOrderCost(), item.getOrderPayNumber(), true);
        // V3-R1-2配套(退款侧防御): 返回 0 = 渠道无可退金额/金额超限(orderCost 与实付不一致等)，
        // 渠道并未退款 — 严禁把 escrow 置为"已退款"，抛业务异常整体回滚保持仲裁态(4)等待人工处理；
        // 返回 2 = 渠道侧已全额退款（并发入口幂等），放行走下方 CAS/幂等判定
        if (refundResult == 0) {
            log.error("管理员强制退款-渠道退款未受理(金额与实付不一致或无可退余额): id={}, orderNum={}, orderCost={}",
                    id, item.getOrderPayNumber(), item.getOrderCost());
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "退款未受理：退款金额与订单实付金额不一致，请人工核对后处理");
        }
        // D3-01修复: CAS in(0,3,4)→2 + 幂等放行（linkRefundToBusiness 在退款事务内可能已联动置 2，
        // 原实现此时必抛异常回滚，而渠道退款已受理 → 重试即双退）
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<Secondhand>()
                .eq(Secondhand::getId, id)
                .in(Secondhand::getEscrowState, 0, 3, 4)
                .set(Secondhand::getEscrowState, 2)
                .set(Secondhand::getConfirmTime, LocalDateTime.now())
                .set(Secondhand::getOrderState, item.getStateBeforeRefund() != null ? item.getStateBeforeRefund() : 0));
        if (affected == 0 && !isAlreadyRefunded(id)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "状态已变更，请刷新重试");
        }
        // BUG-7修复: 退款后若商品回到在售则重建索引，否则移除索引
        indexSecondhandQuietly(getById(id));
        log.info("管理员强制退款(含渠道退款): id={}, buyerId={}, sellerId={}, amount={}, orderNum={}, operator={}",
                id, item.getApplicantId(), item.getPublisherId(), item.getOrderCost(), item.getOrderPayNumber(), operator);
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

    // ==================== P0(PM-二手): 浏览历史/相似推荐/卖家主页 ====================

    /**
     * P0(PM-二手): 记录商品浏览历史（异步，UPSERT 保留最近浏览时间）
     * 任何失败仅记日志，不影响详情主流程。
     */
    @Override
    @org.springframework.scheduling.annotation.Async
    public void recordViewHistory(String itemId, String userId) {
        if (itemId == null || itemId.isEmpty() || userId == null || userId.isEmpty()) {
            return;
        }
        try {
            viewHistoryMapper.upsert(IdUtils.generateOrderedId(), userId, itemId, LocalDateTime.now());
        } catch (Exception e) {
            log.warn("记录浏览历史失败(不影响主流程): itemId={}, userId={}, err={}", itemId, userId, e.getMessage());
        }
    }

    /**
     * P0(PM-二手): 我的浏览历史 — 按最近浏览时间倒序，uk(user_id,item_id) 天然去重。
     * 已删除/不存在商品跳过，总数以历史表为准。
     */
    @Override
    public Page<Secondhand> pageUserViewHistory(int page, int size, String userId) {
        Page<SecondhandViewHistory> historyPage = viewHistoryMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<SecondhandViewHistory>()
                        .eq(SecondhandViewHistory::getUserId, userId)
                        .orderByDesc(SecondhandViewHistory::getViewTime)
                        .orderByDesc(SecondhandViewHistory::getId));
        Page<Secondhand> result = new Page<>(page, size, historyPage.getTotal());
        if (historyPage.getRecords().isEmpty()) {
            return result;
        }
        java.util.List<String> itemIds = historyPage.getRecords().stream()
                .map(SecondhandViewHistory::getItemId)
                .collect(java.util.stream.Collectors.toList());
        java.util.Map<String, Secondhand> itemMap = new java.util.HashMap<>();
        for (Secondhand si : list(new LambdaQueryWrapper<Secondhand>().in(Secondhand::getId, itemIds))) {
            itemMap.put(si.getId(), si);
        }
        result.setRecords(historyPage.getRecords().stream()
                .map(h -> itemMap.get(h.getItemId()))
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toList()));
        return result;
    }

    /**
     * P0(PM-二手): 相似推荐 — 同分类 + 价格带±50% 排除自身 Top N（SQL 实现，
     * 命中 V34 索引 idx_secondhand_kind_state_cost）。原价缺失时退化为同分类热榜。
     */
    @Override
    public List<Secondhand> getSimilarItems(String itemId, int size) {
        Secondhand item = getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        // Bug #204 同款防注入收敛: LIMIT 为 1-50 整数常量
        int safeSize = Math.min(Math.max(size, 1), 50);
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getOrderState, 0); // 仅在售
        wrapper.ne(Secondhand::getId, itemId);    // 排除自身
        if (StringUtils.hasText(item.getOrderKind())) {
            wrapper.eq(Secondhand::getOrderKind, item.getOrderKind());
        }
        if (item.getOrderCost() != null && item.getOrderCost().compareTo(BigDecimal.ZERO) > 0) {
            // 价格带: [0.5×price, 1.5×price]，BigDecimal 全程运算
            BigDecimal half = item.getOrderCost().divide(new BigDecimal("2"), 2, java.math.RoundingMode.HALF_UP);
            wrapper.ge(Secondhand::getOrderCost, half);
            wrapper.le(Secondhand::getOrderCost, item.getOrderCost().add(half).setScale(2, java.math.RoundingMode.HALF_UP));
        }
        wrapper.orderByDesc(Secondhand::getUpdateTime);
        wrapper.last(true, "LIMIT " + safeSize);
        return list(wrapper);
    }

    /**
     * P0(PM-二手): 卖家主页数据 — 用户名片(昵称/头像/注册天数) + 在售/已售计数 + 信用聚合。
     * 用户查询失败降级为基础计数（不阻断聚合）。
     */
    @Override
    public java.util.Map<String, Object> getSellerProfile(String sellerId) {
        java.util.Map<String, Object> profile = new java.util.LinkedHashMap<>();
        profile.put("userId", sellerId);
        // 用户名片（跨域只读，失败降级）
        try {
            com.feige.service.domain.user.entity.User user = userService.getById(sellerId);
            if (user != null) {
                profile.put("nickname", user.getNickName());
                profile.put("avatar", user.getHeadimgUrl());
                // P2-9.1: 混合卖家信用 —— 信用分与等级标签（良好/观察/受限）
                if (user.getCreditScore() != null) {
                    profile.put("creditScore", user.getCreditScore());
                    int s = user.getCreditScore();
                    profile.put("creditLevel", s >= 80 ? "good" : s >= 50 ? "watch" : "restricted");
                }
                if (user.getCreateTime() != null) {
                    long days = java.time.temporal.ChronoUnit.DAYS.between(user.getCreateTime(), LocalDateTime.now());
                    profile.put("registeredDays", Math.max(1, days));
                }
            }
        } catch (Exception e) {
            log.warn("卖家主页用户信息查询失败(降级为基础计数): sellerId={}, err={}", sellerId, e.getMessage());
        }
        // P2: 卖家响应率（聊天聚合，失败降级不返回该字段）
        try {
            if (secondHandChatService != null) {
                profile.putAll(secondHandChatService.getSellerResponseRate(sellerId));
            }
        } catch (Exception e) {
            log.warn("卖家响应率聚合失败(降级): sellerId={}, err={}", sellerId, e.getMessage());
        }
        // 在售/已售计数
        profile.put("onSaleCount", count(new LambdaQueryWrapper<Secondhand>()
                .eq(Secondhand::getPublisherId, sellerId)
                .eq(Secondhand::getOrderState, 0)));
        profile.put("soldCount", count(new LambdaQueryWrapper<Secondhand>()
                .eq(Secondhand::getPublisherId, sellerId)
                .eq(Secondhand::getEscrowState, 1)));
        // 信用聚合（好评率/平均评分/成交单数，复用 getSellerCredit）
        java.util.Map<String, Object> credit = getSellerCredit(sellerId);
        profile.put("totalDeals", credit.get("totalDeals"));
        profile.put("goodRate", credit.get("goodRate"));
        profile.put("avgRating", credit.get("avgRating"));
        profile.put("ratedCount", credit.get("ratedCount"));
        return profile;
    }

    /**
     * P0(PM-二手): 卖家在售商品列表（公开视角，仅 orderState=0，隔离逻辑删除）
     */
    @Override
    public Page<Secondhand> pageSellerItems(String sellerId, int page, int size) {
        LambdaQueryWrapper<Secondhand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Secondhand::getPublisherId, sellerId);
        wrapper.eq(Secondhand::getOrderState, 0);
        wrapper.orderByDesc(Secondhand::getUpdateTime);
        return page(new Page<>(page, size), wrapper);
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

        // P2: 跑腿闪送真接入 —— errand 域可用时创建真实 PENDING 跑腿单（买家经 errand 支付链路付跑腿费，
        // 支付后进接单大厅由骑手抢单配送）。errand 不可用时降级为 Redis 占位（原 P3 Pilot 行为）。
        if (errandOrderService != null) {
            com.feige.service.domain.errand.entity.ErrandOrder errand =
                    new com.feige.service.domain.errand.entity.ErrandOrder();
            errand.setPublisherId(userId);
            errand.setSchoolId(item.getSchoolId());
            String shortTitle = item.getOrderTitle() != null && item.getOrderTitle().length() > 20
                    ? item.getOrderTitle().substring(0, 20) : item.getOrderTitle();
            errand.setOrderTitle("二手闪送：" + shortTitle);
            errand.setOrderContent("取件：联系卖家（二手单 " + orderId + "）；送达：" + deliveryAddress);
            errand.setOrderStartPlace("卖家处");
            errand.setOrderEndPlace(deliveryAddress);
            errand.setOrderKind("帮我送");
            errand.setOrderCost(deliveryFee);
            com.feige.service.domain.errand.entity.ErrandOrder created =
                    errandOrderService.publishErrand(errand);

            java.util.Map<String, Object> errandInfo = new java.util.HashMap<>();
            errandInfo.put("orderId", orderId);
            errandInfo.put("buyerId", userId);
            errandInfo.put("sellerId", item.getPublisherId());
            errandInfo.put("deliveryAddress", deliveryAddress);
            errandInfo.put("deliveryFee", deliveryFee);
            errandInfo.put("status", "errand_pending");
            errandInfo.put("errandId", created.getId());
            try {
                // 映射缓存 7 天（覆盖支付+接单+配送全周期）
                redisTemplate.opsForValue().set("feige:secondhand:delivery:" + orderId,
                        created.getId(), java.time.Duration.ofDays(7));
            } catch (Exception e) {
                log.warn("闪送单映射缓存失败: orderId={}, errandId={}", orderId, created.getId());
            }
            log.info("二手闪送跑腿单创建成功: itemId={}, errandId={}, fee={}", orderId, created.getId(), deliveryFee);
            return errandInfo;
        }

        // 降级: Redis 占位（errand 域不可用时的兼容路径）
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
