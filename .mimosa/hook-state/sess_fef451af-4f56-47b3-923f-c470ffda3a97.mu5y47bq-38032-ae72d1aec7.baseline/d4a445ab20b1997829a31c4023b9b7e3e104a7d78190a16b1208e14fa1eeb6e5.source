package com.feige.service.domain.trade.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.service.OfferMessageCodec;
import com.feige.service.domain.trade.service.SecondHandChatService;
import com.feige.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 二手交易聊天Service实现
 *
 * T4.2修复: sendMessage 写入用 senderId 字段、查询用 userId 字段，字段错位导致消息恒空。
 * 重写为与 ChatServiceImpl 一致的双副本模式：发送者一份(userId=sender, chatterId=receiver)，
 * 接收者一份(userId=receiver, chatterId=sender)，读写统一使用 userId + chaterId 字段。
 */
@Slf4j
@Service
public class SecondHandChatServiceImpl extends ServiceImpl<SecondHandChatMapper, SecondHandChat> implements SecondHandChatService {

    /** V3-R1-2修复(a): 出价接受/改价单笔上限（元）— V4-R1-5 起与 /offer 发送侧共用接口常量 MAX_OFFER_PRICE */
    private static final java.math.BigDecimal MAX_ACCEPT_PRICE = MAX_OFFER_PRICE;

    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.service.domain.trade.service.SecondhandService secondhandService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.mq.MessageProducer messageProducer;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SecondHandChat sendMessage(SecondHandChat chat, String userId) {
        // V3-R2-1修复: 出价消息 messageType 原被硬编码覆盖为 1，导致议价链路端到端断裂。
        // 现按调用方设置透传，且仅放行 1=文本 / 2=出价 / 3=图片(P2-9.4) 三种，其余值一律归一化为文本
        // （messageType=10 商品卡片走 sendItemCard 专用落库，不经本方法）。
        int messageType = (chat.getMessageType() == OfferMessageCodec.MESSAGE_TYPE_OFFER
                || chat.getMessageType() == OfferMessageCodec.MESSAGE_TYPE_IMAGE)
                ? chat.getMessageType()
                : OfferMessageCodec.MESSAGE_TYPE_TEXT;

        // 自发自收拦截
        if (userId.equals(chat.getReceiverId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }

        if (messageType == OfferMessageCodec.MESSAGE_TYPE_OFFER) {
            // 出价消息: content 必须是服务端构造的出价 JSON（结构校验，不走自由文本过滤）
            OfferMessageCodec.parse(chat.getMessageContent());
        } else if (messageType == OfferMessageCodec.MESSAGE_TYPE_IMAGE) {
            // P2-9.4: 图片消息 —— content 为图片 URL，仅校验长度，不走文本敏感词
            if (chat.getMessageContent().length() > 500) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "图片地址无效");
            }
        } else {
            validateTextContent(chat, userId);
        }

        LocalDateTime now = LocalDateTime.now();

        // 发送者副本: userId=sender, chatterId=receiver, state=2(已读), readState=1
        SecondHandChat senderCopy = new SecondHandChat();
        senderCopy.setId(IdUtils.generateOrderedId());
        senderCopy.setSenderId(userId);
        senderCopy.setReceiverId(chat.getReceiverId());
        senderCopy.setUserId(userId);
        senderCopy.setChatterId(chat.getReceiverId());
        senderCopy.setMessageType(messageType);
        senderCopy.setMessageContent(chat.getMessageContent());
        senderCopy.setState(2);
        senderCopy.setReadState(1);
        senderCopy.setCreateTime(now);
        senderCopy.setUpdateTime(now);
        save(senderCopy);

        // 接收者副本: userId=receiver, chatterId=sender, state=1(未读), readState=0
        SecondHandChat receiverCopy = new SecondHandChat();
        receiverCopy.setId(IdUtils.generateOrderedId());
        receiverCopy.setSenderId(userId);
        receiverCopy.setReceiverId(chat.getReceiverId());
        receiverCopy.setUserId(chat.getReceiverId());
        receiverCopy.setChatterId(userId);
        receiverCopy.setMessageType(messageType);
        receiverCopy.setMessageContent(chat.getMessageContent());
        receiverCopy.setState(1);
        receiverCopy.setReadState(0);
        receiverCopy.setCreateTime(now);
        receiverCopy.setUpdateTime(now);
        save(receiverCopy);

        log.info("二手聊天发送成功: sender={}, receiver={}, messageType={}", userId, chat.getReceiverId(), messageType);
        return senderCopy;
    }

    /**
     * 文本消息校验：非空/长度/XSS消毒/敏感词过滤（出价消息走 OfferMessageCodec 结构校验，不经此路径）
     */
    private void validateTextContent(SecondHandChat chat, String userId) {
        // 内容校验和XSS过滤
        if (chat.getMessageContent() == null || chat.getMessageContent().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        if (chat.getMessageContent().length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容过长");
        }
        // 安全修复: 使用Jsoup做XSS消毒（与ChatServiceImpl/ChatWebSocketHandler一致），弱正则可被绕过
        String sanitizedContent = Jsoup.clean(chat.getMessageContent(), Safelist.none());
        if (sanitizedContent.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "消息内容不能为空");
        }
        // H-6修复: 敏感词/诈骗话术过滤 — 检测站外引流和诈骗模式
        String warning = detectSensitiveContent(sanitizedContent);
        if (warning != null) {
            log.warn("二手聊天敏感内容拦截: sender={}, receiver={}, warning={}", userId, chat.getReceiverId(), warning);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, warning);
        }
        chat.setMessageContent(sanitizedContent);
    }

    @Override
    public List<SecondHandChat> getChatList(String userId, String chatterId) {
        // Bug #215修复: getChatList增加分页，原实现返回全部消息，大量消息时内存溢出
        return getChatListPage(userId, chatterId, 1, 200).getRecords();
    }

    @Override
    public com.baomidou.mybatisplus.extension.plugins.pagination.Page<SecondHandChat> getChatListPage(
            String userId, String chatterId, int pageNum, int pageSize) {
        // Bug #215: 分页查询聊天记录，默认每次最多200条
        if (pageSize > 200) {
            pageSize = 200;
        }
        LambdaQueryWrapper<SecondHandChat> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SecondHandChat::getUserId, userId);
        if (chatterId != null) {
            wrapper.eq(SecondHandChat::getChatterId, chatterId);
        }
        wrapper.orderByDesc(SecondHandChat::getCreateTime);
        return page(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(pageNum, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markRead(String chatId, String userId) {
        // CAS原子UPDATE防止并发重复标记已读
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>()
                .eq(SecondHandChat::getId, chatId)
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0)
                .set(SecondHandChat::getReadState, 1)
                .set(SecondHandChat::getState, 2)
                .set(SecondHandChat::getUpdateTime, LocalDateTime.now()));

        if (affected == 0) {
            SecondHandChat chat = getById(chatId);
            if (chat == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "消息不存在");
            }
            if (!userId.equals(chat.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作");
            }
            // 已读过，幂等返回
        }
    }

    @Override
    public long getUnreadCount(String userId) {
        return count(new LambdaQueryWrapper<SecondHandChat>()
                .eq(SecondHandChat::getUserId, userId)
                .eq(SecondHandChat::getReadState, 0));
    }

    /**
     * P2: 卖家接受出价并更新商品价格
     *
     * V3-R1-2修复（超付链三件套）:
     * <ol>
     *   <li>newPrice 金额校验: >0、最多两位小数、上限 10000 元（与提现单笔限额对齐）；
     *       且必须与出价消息内金额完全一致 — 接受出价只能"按出价成交"，价格不接受改单；</li>
     *   <li>改价 CAS 仅在售可改: 委托 SecondhandServiceImpl.updatePrice（其 CAS 带
     *       eq(orderState,0)，与购买/下架并发互斥），杜绝"已售订单改价放大托管打款"超付链
     *       （executeEscrowPayment 按 item.getOrderCost() 实时取值）；updatePrice 同时负责
     *       改价后重建 ES 索引，保持搜索价格一致；</li>
     *   <li>chatId 必须是本商品的 messageType=2 出价消息: 服务端 parse 出价 JSON，
     *       校验消息内 itemId 与请求 itemId 一致、消息内 price 与请求 newPrice 一致，
     *       防止用任意普通文本消息（或指向其他商品的出价）伪造"接受出价"改价。</li>
     * </ol>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptOfferAndUpdatePrice(String chatId, String sellerId, java.math.BigDecimal newPrice, String itemId) {
        // 0. 金额三重校验（>0 / scale≤2 / 上限）
        validateOfferPrice(newPrice);
        // 1. 查找出价消息
        SecondHandChat offerMsg = getById(chatId);
        if (offerMsg == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "出价消息不存在");
        }
        // 2. 验证卖家身份：接收者=卖家
        if (!sellerId.equals(offerMsg.getReceiverId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有卖家可以接受出价");
        }
        // 3. V3-R1-2修复(c): 消息必须是出价消息(type=2)，且解析出的商品/金额与请求一致
        if (offerMsg.getMessageType() != OfferMessageCodec.MESSAGE_TYPE_OFFER) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该消息不是出价消息，无法接受");
        }
        OfferMessageCodec.OfferPayload payload = OfferMessageCodec.parse(offerMsg.getMessageContent());
        if (payload.itemId() == null || !payload.itemId().equals(itemId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "出价消息与商品不匹配，无法接受");
        }
        if (newPrice.compareTo(payload.price()) != 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "接受金额必须与出价金额一致");
        }
        // 4. 商品校验（存在性/发布者）+ 在售 CAS 改价（updatePrice 内部 CAS eq(orderState,0)）
        // Claim the offer with a database CAS. Repeated or concurrent accepts become no-ops
        // after the first request, so price updates and notifications happen only once.
        int claimed = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>()
                .eq(SecondHandChat::getId, chatId)
                .eq(SecondHandChat::getReceiverId, sellerId)
                .eq(SecondHandChat::getMessageType, OfferMessageCodec.MESSAGE_TYPE_OFFER)
                .eq(SecondHandChat::getOfferState, SecondHandChat.OFFER_STATE_PENDING)
                .set(SecondHandChat::getOfferState, SecondHandChat.OFFER_STATE_ACCEPTED)
                .set(SecondHandChat::getUpdateTime, LocalDateTime.now()));
        if (claimed == 0) {
            SecondHandChat current = getById(chatId);
            if (current != null && current.getOfferState() == SecondHandChat.OFFER_STATE_ACCEPTED) {
                log.info("Offer already accepted; treating repeated request as idempotent: chatId={}, seller={}", chatId, sellerId);
                return;
            }
            throw new BusinessException(ErrorCode.CONCURRENT_UPDATE_FAILED,
                    "Offer state changed concurrently; please refresh and retry");
        }

        // sendMessage stores one row per participant. The CAS above claims the seller's
        // row (the row used to trigger this operation); mirror the state to the buyer's
        // row so both conversation views expose the same offer lifecycle state.
        var buyerCopy = new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SecondHandChat>()
                .eq(SecondHandChat::getSenderId, offerMsg.getSenderId())
                .eq(SecondHandChat::getReceiverId, offerMsg.getReceiverId())
                .eq(SecondHandChat::getUserId, offerMsg.getSenderId())
                .eq(SecondHandChat::getChatterId, offerMsg.getReceiverId())
                .eq(SecondHandChat::getMessageType, OfferMessageCodec.MESSAGE_TYPE_OFFER)
                .eq(SecondHandChat::getMessageContent, offerMsg.getMessageContent())
                .eq(SecondHandChat::getOfferState, SecondHandChat.OFFER_STATE_PENDING);
        if (offerMsg.getCreateTime() != null) {
            buyerCopy.eq(SecondHandChat::getCreateTime, offerMsg.getCreateTime());
        }
        buyerCopy.set(SecondHandChat::getOfferState, SecondHandChat.OFFER_STATE_ACCEPTED)
                .set(SecondHandChat::getUpdateTime, LocalDateTime.now());
        baseMapper.update(null, buyerCopy);

        com.feige.service.domain.trade.entity.Secondhand item = secondhandService.getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!sellerId.equals(item.getPublisherId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有商品发布者可以改价");
        }
        secondhandService.updatePrice(itemId, newPrice, sellerId);
        // 5. Bug #216修复: 发送系统消息通知买家（复用既有 sendMessage 双副本机制，messageType 不设置
        //    即 0(普通消息)，经 sendMessage 归一化为文本落库；内容含 ¥x.xx 规范金额，供前端
        //    "出价已接受"纯前端推断匹配 — V4-R2-1）。多次 accept 的通知噪音由前端已接受态收敛。
        SecondHandChat notify = new SecondHandChat();
        notify.setReceiverId(offerMsg.getSenderId());
        notify.setMessageContent("卖家已接受出价 ¥" + newPrice.setScale(2).toPlainString() + "，请尽快下单。");
        sendMessage(notify, sellerId);
        // Bug #216: 尝试发送实时通知（WebSocket推送）
        try {
            notifyUser(offerMsg.getSenderId(), "出价被接受", "卖家已接受您的出价，请尽快下单");
        } catch (Exception e) {
            log.warn("发送实时通知失败: userId={}, error={}", offerMsg.getSenderId(), e.getMessage());
        }
        log.info("卖家接受出价: seller={}, buyer={}, itemId={}, newPrice={}", sellerId, offerMsg.getSenderId(), itemId, newPrice);
    }

    /**
     * V3-R1-2修复(a): 出价接受金额校验 — 大于0、最多两位小数、单笔上限 10000 元
     * （与 WalletServiceImpl.withdraw 单笔限额同量级，防超大值落库放大担保打款）
     */
    private void validateOfferPrice(java.math.BigDecimal price) {
        if (price == null || price.signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "价格必须大于0");
        }
        if (price.scale() > 2) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "价格最多支持两位小数");
        }
        if (price.compareTo(MAX_ACCEPT_PRICE) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "价格不能超过" + MAX_ACCEPT_PRICE.toPlainString() + "元");
        }
    }

    /**
     * P3: 发送商品卡片消息
     * IM统一: messageType=10 表示商品卡片消息
     * 消息内容为商品ID，前端根据ID渲染商品卡片
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SecondHandChat sendItemCard(String receiverId, String itemId, String senderId) {
        if (senderId.equals(receiverId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能给自己发消息");
        }
        // 验证商品存在
        com.feige.service.domain.trade.entity.Secondhand item = secondhandService.getById(itemId);
        if (item == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在");
        }

        LocalDateTime now = LocalDateTime.now();
        // 发送者副本
        SecondHandChat senderCopy = new SecondHandChat();
        senderCopy.setId(IdUtils.generateOrderedId());
        senderCopy.setSenderId(senderId);
        senderCopy.setReceiverId(receiverId);
        senderCopy.setUserId(senderId);
        senderCopy.setChatterId(receiverId);
        senderCopy.setMessageType(10); // 商品卡片消息
        senderCopy.setMessageContent(itemId); // 内容为商品ID
        senderCopy.setState(2);
        senderCopy.setReadState(1);
        senderCopy.setCreateTime(now);
        senderCopy.setUpdateTime(now);
        save(senderCopy);

        // 接收者副本
        SecondHandChat receiverCopy = new SecondHandChat();
        receiverCopy.setId(IdUtils.generateOrderedId());
        receiverCopy.setSenderId(senderId);
        receiverCopy.setReceiverId(receiverId);
        receiverCopy.setUserId(receiverId);
        receiverCopy.setChatterId(senderId);
        receiverCopy.setMessageType(10);
        receiverCopy.setMessageContent(itemId);
        receiverCopy.setState(1);
        receiverCopy.setReadState(0);
        receiverCopy.setCreateTime(now);
        receiverCopy.setUpdateTime(now);
        save(receiverCopy);

        log.info("二手商品卡片消息发送: sender={}, receiver={}, itemId={}", senderId, receiverId, itemId);
        return senderCopy;
    }

    /**
     * P2: 卖家响应率 —— 以"买家发来首条消息"为样本（每个买家一个样本），
     * 统计卖家在这些会话中有任意回复的占比。单卖家扫描上限 2000 条，校园规模可控。
     */
    @Override
    public java.util.Map<String, Object> getSellerResponseRate(String sellerId) {
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("rate", 0);
        result.put("responded", 0);
        result.put("total", 0);
        if (sellerId == null || sellerId.isEmpty()) {
            return result;
        }
        try {
            // 卖家副本（user_id=seller），抽取买家首条消息样本
            List<SecondHandChat> all = list(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SecondHandChat>()
                    .eq(SecondHandChat::getUserId, sellerId)
                    .orderByAsc(SecondHandChat::getCreateTime)
                    .last("LIMIT 2000"));
            if (all.isEmpty()) {
                return result;
            }
            // 每个买家(chatterId)的首条消息时间 & 卖家在其之后的回复
            java.util.Map<String, java.time.LocalDateTime> firstBuyerMsg = new java.util.LinkedHashMap<>();
            java.util.Set<String> respondedBuyers = new java.util.HashSet<>();
            for (SecondHandChat m : all) {
                boolean fromBuyer = !sellerId.equals(m.getSenderId()) && sellerId.equals(m.getUserId());
                if (fromBuyer && m.getCreateTime() != null) {
                    firstBuyerMsg.putIfAbsent(m.getChatterId(), m.getCreateTime());
                }
            }
            // 第二遍：卖家回复时间晚于对应买家首条消息 → 已响应
            for (SecondHandChat m : all) {
                if (!sellerId.equals(m.getSenderId()) || m.getCreateTime() == null) continue;
                java.time.LocalDateTime first = firstBuyerMsg.get(m.getChatterId());
                if (first != null && !m.getCreateTime().isBefore(first)) {
                    respondedBuyers.add(m.getChatterId());
                }
            }
            int total = firstBuyerMsg.size();
            int responded = respondedBuyers.size();
            result.put("total", total);
            result.put("responded", responded);
            result.put("rate", total == 0 ? 0 : Math.round(responded * 100.0 / total));
        } catch (Exception e) {
            log.warn("卖家响应率聚合失败: sellerId={}, err={}", sellerId, e.getMessage());
        }
        return result;
    }

    /**
     * H-6修复: 敏感词/诈骗话术检测
     * 检测站外引流（加微信/QQ/电话）和诈骗话术（线下转账/先款后货等）
     * @return 拦截原因，null 表示通过
     */
    private String detectSensitiveContent(String content) {
        if (content == null) return null;
        String lower = content.toLowerCase();
        // 站外引流/诈骗话术模式
        String[] scamPatterns = {
            "加微信", "加q", "加qq", "微信号", "qq号", "v信", "vx", "加v",
            "扫码", "二维码付款", "线下转账", "银行转账", "支付宝转账",
            "先付款", "先打款", "先交钱", "定金", "预付款",
            "假客服", "退款理赔", "刷单", "兼职刷",
        };
        for (String pattern : scamPatterns) {
            if (lower.contains(pattern.toLowerCase())) {
                return "消息包含敏感内容（禁止站外引流/线下交易），请使用平台担保交易";
            }
        }
        // 电话号码检测（11位手机号）
        if (content.matches(".*1[3-9]\\d{9}.*")) {
            return "消息包含手机号，请使用平台担保交易，禁止站外引流";
        }
        // Bug #217修复: QQ号检测改进
        // 原正则 .*\\b[1-9]\\d{4,11}\\b.* 配合 lower.contains("qq") 条件
        // 问题1: \\b 在数字边界不总是正常工作
        // 问题2: 只要内容中任何位置出现"qq"就触发，过于宽浮
        // 修复: 改为检测"qq"后紧跟数字的模式，或"qq号"后跟数字
        if (content.matches(".*(?:qq|扣扣|q\\s*号).{0,3}[1-9]\\d{4,11}.*")
                || content.matches(".*[1-9]\\d{4,11}.{0,3}(?:qq|扣扣).*")) {
            return "消息包含QQ号，请使用平台担保交易，禁止站外引流";
        }
        return null;
    }

    /**
     * Bug #216: 发送实时通知给用户
     * 通过MQ发送异步通知，由WebSocket消费端推送给在线用户
     */
    private void notifyUser(String userId, String title, String content) {
        if (messageProducer == null) {
            log.debug("MessageProducer未注入，跳过实时通知: userId={}", userId);
            return;
        }
        try {
            messageProducer.sendNotification(
                    com.feige.service.mq.NotificationMessage.builder()
                            .type(com.feige.service.mq.NotificationMessage.NotificationType.ORDER_STATUS)
                            .toUserId(userId)
                            .title(title)
                            .content(content)
                            .build()
            );
        } catch (Exception e) {
            log.warn("发送MQ通知失败: userId={}, error={}", userId, e.getMessage());
        }
    }

}
