package com.feige.service.ai;

import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.List;

/**
 * 智能客服服务
 * <p>
 * 流程:
 * 1. NLP 意图识别
 * 2. 常见问题 → AI 直接回答 (RAG)
 * 3. 订单问题 → 查询订单状态 + AI 组织回复
 * 4. 投诉建议 → 创建工单 + AI 情感分析标记优先级
 * 5. 复杂问题 → 转人工客服
 * </p>
 */
@Slf4j
@Service
public class SmartCustomerService {

    @Autowired
    private ErrandOrderService errandOrderService;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    private static final String FAQ_KNOWLEDGE_KEY = "feige:ai:faq:";   // Redis Hash: keyword → answer
    private static final String TICKET_KEY = "feige:ticket:list";       // Redis List: ticket IDs
    // SVC-AI-CS-01: 复用 ObjectMapper 实例
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON_MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * 意图枚举
     */
    public enum Intent {
        FAQ,            // 常见问题
        ORDER_QUERY,    // 订单查询
        COMPLAINT,      // 投诉建议
        ERRAND_TRACKING,// 跑腿追踪
        PAYMENT_ISSUE,  // 支付问题
        ACCOUNT_ISSUE,  // 账号问题
        HUMAN_TRANSFER  // 转人工
    }

    /**
     * 处理用户消息
     */
    public CustomerServiceResponse handleMessage(Long userId, String message) {
        log.info("智能客服处理消息: userId={} message={}", userId, message);

        // 1. 意图识别
        Intent intent = recognizeIntent(message);
        log.info("意图识别结果: userId={} intent={}", userId, intent);

        // 2. 根据意图路由处理
        return switch (intent) {
            case FAQ -> handleFAQ(message);
            case ORDER_QUERY -> handleOrderQuery(userId, message);
            case COMPLAINT -> handleComplaint(userId, message);
            case ERRAND_TRACKING -> handleErrandTracking(userId, message);
            case PAYMENT_ISSUE -> handlePaymentIssue(userId, message);
            case ACCOUNT_ISSUE -> handleAccountIssue(userId, message);
            case HUMAN_TRANSFER -> transferToHuman(userId, message);
        };
    }

    /**
     * NLP 意图识别
     */
    private Intent recognizeIntent(String message) {
        String lower = message.toLowerCase();

        // 关键词匹配 (降级方案) — 优先匹配强意图关键词，再匹配主题关键词，最后匹配通用关键词
        // 1. 强意图: 投诉/转人工 (即使用户提到"骑手"等主题词，投诉意图优先)
        if (containsAny(lower, "投诉", "建议", "反馈", "举报")) return Intent.COMPLAINT;
        if (containsAny(lower, "人工", "客服", "转人工", "真人")) return Intent.HUMAN_TRANSFER;
        // 2. 主题意图: 跑腿/支付/账号 (比通用"订单"更具体)
        if (containsAny(lower, "跑腿", "骑手", "配送", "送达")) return Intent.ERRAND_TRACKING;
        if (containsAny(lower, "支付", "退款", "扣款", "余额")) return Intent.PAYMENT_ISSUE;
        if (containsAny(lower, "账号", "密码", "登录", "封禁", "解封")) return Intent.ACCOUNT_ISSUE;
        // 3. 通用意图: 订单查询
        if (containsAny(lower, "订单", "查询", "状态", "进度")) return Intent.ORDER_QUERY;

        // 默认: 常见问题
        return Intent.FAQ;
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    /**
     * FAQ: 通过 Redis 知识库匹配回答
     */
    private CustomerServiceResponse handleFAQ(String message) {
        // 从 Redis Hash 中匹配 FAQ
        try {
            // SVC-AI-CS-02修复: 从 Redis Hash 获取所有 key，不再硬编码关键词列表
            // 这样管理员可以在后台动态添加 FAQ 关键词而无需修改代码
            java.util.Set<Object> faqKeys = redisTemplate.opsForHash().keys(FAQ_KNOWLEDGE_KEY);
            if (faqKeys != null && !faqKeys.isEmpty()) {
                for (Object keyObj : faqKeys) {
                    String keyword = keyObj.toString();
                    if (message.contains(keyword)) {
                        Object answer = redisTemplate.opsForHash().get(FAQ_KNOWLEDGE_KEY, keyword);
                        if (answer != null) {
                            return CustomerServiceResponse.builder()
                                .intent(Intent.FAQ)
                                .reply(answer.toString())
                                .needHuman(false)
                                .build();
                        }
                    }
                }
            }
            // 降级: 如果 Redis 无 FAQ 数据，使用硬编码默认关键词
            for (String keyword : new String[]{"注册", "密码", "积分", "签到", "提现", "充值", "发帖", "评论"}) {
                if (message.contains(keyword)) {
                    Object answer = redisTemplate.opsForHash().get(FAQ_KNOWLEDGE_KEY, keyword);
                    if (answer != null) {
                        return CustomerServiceResponse.builder()
                            .intent(Intent.FAQ)
                            .reply(answer.toString())
                            .needHuman(false)
                            .build();
                    }
                }
            }
        } catch (Exception e) {
            log.warn("FAQ 知识库查询失败: {}", e.getMessage());
        }

        // 默认回复
        return CustomerServiceResponse.builder()
            .intent(Intent.FAQ)
            .reply("您好！您的问题已收到。您可以尝试更详细地描述您的问题，或输入「转人工」联系客服。")
            .needHuman(false)
            .build();
    }

    /**
     * 订单查询: 查询用户最近订单状态
     */
    private CustomerServiceResponse handleOrderQuery(Long userId, String message) {
        // SVC-AI-CS-04修复: 提取通用查询逻辑，与 handleErrandTracking 复用
        ErrandOrder latestOrder = queryLatestErrandOrder(userId);
        if (latestOrder != null) {
            String statusText = mapErrandStatus(latestOrder.getOrderState());
            String reply = String.format(
                "您最近的跑腿订单 (编号: %s) 当前状态: %s。",
                latestOrder.getOrderCode(), statusText
            );
            return CustomerServiceResponse.builder()
                .intent(Intent.ORDER_QUERY)
                .reply(reply)
                .needHuman(false)
                .build();
        }

        return CustomerServiceResponse.builder()
            .intent(Intent.ORDER_QUERY)
            .reply("未找到您的近期订单。如需帮助，请提供订单号或输入「转人工」。")
            .needHuman(false)
            .build();
    }

    /**
     * 投诉建议: 创建工单 + AI 情感分析
     */
    private CustomerServiceResponse handleComplaint(Long userId, String message) {
        // 情感分析 (判断紧急程度)
        String sentiment = analyzeSentiment(message);
        int priority = "negative".equals(sentiment) ? 1 : 3; // 1=高, 3=低

        // 创建工单 (写入 Redis List)
        try {
            String ticketId = "T" + System.currentTimeMillis();
            // SVC-AI-CS-01 修复: 使用 JSON 序列化替代 | 分隔符，防止消息含 | 导致解析错乱
            String ticketData = JSON_MAPPER.writeValueAsString(
                    new java.util.LinkedHashMap<String, Object>() {{
                        put("ticketId", ticketId);
                        put("userId", userId);
                        put("priority", priority);
                        put("message", message);
                    }}
            );
            redisTemplate.opsForList().leftPush(TICKET_KEY, ticketData);
            log.info("工单已创建: ticketId={} userId={} priority={}", ticketId, userId, priority);
        } catch (Exception e) {
            log.warn("创建工单失败: userId={} | error={}", userId, e.getMessage());
        }

        return CustomerServiceResponse.builder()
            .intent(Intent.COMPLAINT)
            .reply("您的反馈已收到，工单已创建。我们会尽快处理，请耐心等待。")
            .needHuman(true)
            .priority(priority)
            .build();
    }

    /**
     * 跑腿追踪
     */
    private CustomerServiceResponse handleErrandTracking(Long userId, String message) {
        // SVC-AI-CS-04修复: 复用通用查询逻辑
        ErrandOrder latestOrder = queryLatestErrandOrder(userId);
        if (latestOrder != null) {
            String statusText = mapErrandStatus(latestOrder.getOrderState());
            String reply = String.format(
                "您的跑腿订单 (编号: %s) 状态: %s。%s",
                latestOrder.getOrderCode(), statusText,
                getStatusFollowUp(latestOrder.getOrderState())
            );
            return CustomerServiceResponse.builder()
                .intent(Intent.ERRAND_TRACKING)
                .reply(reply)
                .needHuman(false)
                .build();
        }

        return CustomerServiceResponse.builder()
            .intent(Intent.ERRAND_TRACKING)
            .reply("未找到您的跑腿订单。如需帮助，请提供订单号。")
            .needHuman(false)
            .build();
    }

    /**
     * SVC-AI-CS-04修复: 提取通用的“查询用户最近跑腿订单”逻辑，消除 handleOrderQuery 和 handleErrandTracking 的代码重复
     */
    private ErrandOrder queryLatestErrandOrder(Long userId) {
        try {
            LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(ErrandOrder::getPublisherId, String.valueOf(userId))
                   .orderByDesc(ErrandOrder::getCreateTime)
                   .last("LIMIT 1");
            return errandOrderService.getOne(wrapper, false);
        } catch (Exception e) {
            log.warn("查询用户最近跑腿订单失败: userId={} | error={}", userId, e.getMessage());
            return null;
        }
    }

    /**
     * 支付问题 — 查询用户支付记录
     */
    private CustomerServiceResponse handlePaymentIssue(Long userId, String message) {
        try {
            // 查询用户最近的支付记录
            LambdaQueryWrapper<PayRecord> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(PayRecord::getUserId, String.valueOf(userId))
                   .orderByDesc(PayRecord::getCreateTime)
                   .last("LIMIT 1");

            PayRecord latestPay = paymentService.getOne(wrapper, false);

            if (latestPay != null) {
                String payStatus = mapPayStatus(latestPay.getPayState());
                String reply = String.format(
                    "您最近的支付记录 (订单号: %s) 状态: %s。如需退款，请联系人工客服处理。",
                    latestPay.getOrderNum(), payStatus
                );
                return CustomerServiceResponse.builder()
                    .intent(Intent.PAYMENT_ISSUE)
                    .reply(reply)
                    .needHuman(true)
                    .priority(2)
                    .build();
            }
        } catch (Exception e) {
            log.warn("支付记录查询失败: userId={} | error={}", userId, e.getMessage());
        }

        return CustomerServiceResponse.builder()
            .intent(Intent.PAYMENT_ISSUE)
            .reply("未找到您的支付记录。如需退款或查询扣款，请联系人工客服。")
            .needHuman(true)
            .priority(2)
            .build();
    }

    /**
     * 账号问题
     */
    private CustomerServiceResponse handleAccountIssue(Long userId, String message) {
        return CustomerServiceResponse.builder()
            .intent(Intent.ACCOUNT_ISSUE)
            .reply("账号问题需要人工核实，正在为您转接客服。")
            .needHuman(true)
            .priority(1)
            .build();
    }

    /**
     * 转人工客服
     */
    private CustomerServiceResponse transferToHuman(Long userId, String message) {
        return CustomerServiceResponse.builder()
            .intent(Intent.HUMAN_TRANSFER)
            .reply("正在为您转接人工客服，请稍候...")
            .needHuman(true)
            .priority(3)
            .build();
    }

    /**
     * 情感分析 (简单实现)
     */
    private String analyzeSentiment(String message) {
        String lower = message.toLowerCase();
        if (containsAny(lower, "愤怒", "生气", "差评", "恶心", "离谱", "投诉")) {
            return "negative";
        }
        if (containsAny(lower, "满意", "感谢", "好的", "不错")) {
            return "positive";
        }
        return "neutral";
    }

    /**
     * 映射跑腿订单状态为中文描述
     */
    /**
     * 映射跑腿订单状态为中文描述 (orderState: 0=待接单, 1=已接单, 2=配送中, 3=已完成, 4=已取消)
     */
    private String mapErrandStatus(Integer orderState) {
        if (orderState == null) return "未知";
        return switch (orderState) {
            case 0 -> "待接单";
            case 1 -> "已接单";
            case 2 -> "配送中";
            case 3 -> "已完成";
            case 4 -> "已取消";
            default -> "未知";
        };
    }

    /**
     * 根据订单状态返回跟进描述
     */
    private String getStatusFollowUp(Integer orderState) {
        if (orderState == null) return "";
        return switch (orderState) {
            case 0 -> "正在为您匹配骑手，请耐心等待。";
            case 1 -> "骑手已接单，即将开始配送。";
            case 2 -> "骑手正在配送中，请保持电话畅通。";
            case 3 -> "订单已完成，感谢您的使用！";
            case 4 -> "订单已取消。";
            default -> "";
        };
    }

    /**
     * 映射支付状态为中文描述
     */
    /**
     * 映射支付状态为中文描述 (payState: 0=待支付, 1=已支付, 2=已退款, 3=支付失败)
     */
    private String mapPayStatus(Integer payState) {
        if (payState == null) return "未知";
        return switch (payState) {
            case 0 -> "待支付";
            case 1 -> "已支付";
            case 2 -> "已退款";
            case 3 -> "支付失败";
            default -> "未知";
        };
    }

    /**
     * 客服响应
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CustomerServiceResponse implements Serializable {
        private Intent intent;
        private String reply;
        private boolean needHuman;
        private Integer priority; // 1=高, 2=中, 3=低
        private List<String> suggestedQuestions; // 推荐问题
    }
}
