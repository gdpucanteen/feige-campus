package com.feige.web.dto;

import com.feige.web.dto.content.CommentPublishDTO;
import com.feige.web.dto.content.ContentPublishDTO;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C表修复: DTO 校验注解覆盖测试 — 手工触发 jakarta 校验（单测无 Web 层校验器上下文），
 * 对 Top20 修复逐项断言"非法值被拦截 / 合法值放行"。
 */
@DisplayName("DTO 校验注解覆盖测试(C表修复)")
class DtoValidationCoverageTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static <T> Set<jakarta.validation.ConstraintViolation<T>> validate(T dto) {
        return validator.validate(dto);
    }

    private static <T> boolean hasMessage(Set<jakarta.validation.ConstraintViolation<T>> violations, String keyword) {
        return violations.stream().anyMatch(v -> v.getMessage().contains(keyword));
    }

    // ==================== #1 offerPrice ====================

    @Test
    @DisplayName("#1 出价金额-负数/0/超精度被拦截，正常值放行")
    void offerPrice_validation() {
        SecondHandChatSendDTO dto = new SecondHandChatSendDTO();
        dto.setReceiverId("u1");
        dto.setOfferPrice(new BigDecimal("-1.00"));
        assertTrue(hasMessage(validate(dto), "出价金额必须大于0"));
        dto.setOfferPrice(BigDecimal.ZERO);
        assertTrue(hasMessage(validate(dto), "出价金额必须大于0"));
        dto.setOfferPrice(new BigDecimal("1.999"));
        assertTrue(hasMessage(validate(dto), "出价金额格式不合法"));
        dto.setOfferPrice(new BigDecimal("10.50"));
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #2 orderCost ====================

    @Test
    @DisplayName("#2 任务订单金额-0/负数被拦截")
    void taskOrderCost_validation() {
        TaskOrderCreateDTO dto = new TaskOrderCreateDTO();
        dto.setOrderContent("代取快递");
        dto.setOrderCost(BigDecimal.ZERO);
        assertTrue(hasMessage(validate(dto), "订单金额必须大于0"));
        dto.setOrderCost(new BigDecimal("-5"));
        assertTrue(hasMessage(validate(dto), "订单金额必须大于0"));
        dto.setOrderCost(new BigDecimal("3.14159"));
        assertTrue(hasMessage(validate(dto), "订单金额格式不合法"));
        dto.setOrderCost(new BigDecimal("9.90"));
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #3 deposit ====================

    @Test
    @DisplayName("#3 活动押金-负数被拦截/0与两位小数放行")
    void deposit_validation() {
        ActivityCreateDTO dto = new ActivityCreateDTO();
        dto.setTitle("夜跑");
        dto.setDeposit(new BigDecimal("-0.01"));
        assertTrue(hasMessage(validate(dto), "押金不能为负"));
        dto.setDeposit(new BigDecimal("1.005"));
        assertTrue(hasMessage(validate(dto), "押金金额格式不合法"));
        dto.setDeposit(BigDecimal.ZERO);
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #4 rewardNumber ====================

    @Test
    @DisplayName("#4 悬赏数量-0/负数/超大被拦截")
    void rewardNumber_validation() {
        RewardCreateDTO dto = new RewardCreateDTO();
        dto.setContentId("c1");
        dto.setRewardNumber(0);
        assertTrue(hasMessage(validate(dto), "悬赏数量至少为1"));
        dto.setRewardNumber(-3);
        assertTrue(hasMessage(validate(dto), "悬赏数量至少为1"));
        dto.setRewardNumber(99999);
        assertTrue(hasMessage(validate(dto), "悬赏数量不能超过10000"));
        dto.setRewardNumber(5);
        assertTrue(validate(dto).isEmpty());
        dto.setRewardKind(2);
        assertTrue(hasMessage(validate(dto), "悬赏类型不合法"));
    }

    // ==================== #5/#6 party ====================

    @Test
    @DisplayName("#5/#6 组局-负价格/负名额/超大名额被拦截，0元(AA)放行；address/lat 限长与列宽对齐")
    void party_validation() {
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("剧本杀");
        dto.setPrice(new BigDecimal("-1"));
        assertTrue(hasMessage(validate(dto), "价格不能为负"));
        dto.setPrice(new BigDecimal("88.888"));
        assertTrue(hasMessage(validate(dto), "价格格式不合法"));
        dto.setPrice(BigDecimal.ZERO);
        dto.setNum(-1);
        assertTrue(hasMessage(validate(dto), "名额不能为负"));
        dto.setNum(1000);
        assertTrue(hasMessage(validate(dto), "名额超出上限"));
        dto.setNum(6);
        // V10-3(P2)修复: address @Size 与 bbs_party.address VARCHAR(200) 对齐
        // （原 255 超出列宽，201~255 字符穿校验后落库 MySQL strict 1406 → 兜底 500）
        dto.setAddress("路".repeat(201));
        assertTrue(hasMessage(validate(dto), "地址不能超过200字"));
        dto.setAddress("路".repeat(200));
        // V10-3 同波对齐: lat/lng 与 VARCHAR(20) 列宽一致
        dto.setLat("1".repeat(21));
        assertTrue(hasMessage(validate(dto), "纬度不能超过20字"));
        dto.setLat("39.9042");
        dto.setLng("116.4074");
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #7 courseTable ====================

    @Test
    @DisplayName("#7 课表-周几=9/节次=0被拦截，1-7放行")
    void courseTable_validation() {
        CourseTableCreateDTO dto = new CourseTableCreateDTO();
        dto.setCourseName("高等数学");
        dto.setWeekDay(9);
        assertTrue(hasMessage(validate(dto), "星期几"));
        dto.setWeekDay(1);
        dto.setSectionStart(0);
        assertTrue(hasMessage(validate(dto), "节次"));
        dto.setSectionStart(2);
        dto.setSectionEnd(3);
        dto.setStartWeek(1);
        dto.setEndWeek(16);
        dto.setCredits(3.5);
        assertTrue(validate(dto).isEmpty());
        dto.setCredits(-1.0);
        assertTrue(hasMessage(validate(dto), "学分不能为负"));
    }

    // ==================== #8/#9 contentPublish ====================

    @Test
    @DisplayName("#8 帖子枚举-contentType/visibleRange/mediaType 越界被拦截")
    void contentPublish_enumValidation() {
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle("t");
        dto.setContentText("hello");
        dto.setContentType(9);
        assertTrue(hasMessage(validate(dto), "内容类型不合法"));
        dto.setContentType(2);
        dto.setVisibleRange(5);
        assertTrue(hasMessage(validate(dto), "可见范围不合法"));
        dto.setVisibleRange(0);
        dto.setMediaType(3);
        assertTrue(hasMessage(validate(dto), "媒体类型不合法"));
        dto.setMediaType(1);
        assertTrue(validate(dto).isEmpty());
    }

    @Test
    @DisplayName("#8 contentUrl-空串/null 放行(文字帖)，总长 512 与列宽对齐（V6-R2-1: 结构化校验移交 ContentMediaUrlsValidator）")
    void contentPublish_urlValidation() {
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle("t");
        dto.setContentText("hello");
        // 文字帖发空串 — 原 @Pattern 对空串整串 matches 导致全量 400 的缺陷点
        dto.setContentUrl("");
        assertTrue(validate(dto).isEmpty(), "文字帖空串应放行");
        dto.setContentUrl(null);
        assertTrue(validate(dto).isEmpty());
        // DTO 只保留长度校验，上限与 bbs_content.contentUrl VARCHAR(512) 对齐
        dto.setContentUrl("a".repeat(513));
        assertTrue(hasMessage(validate(dto), "内容链接不能超过512字"));
        dto.setContentUrl("a".repeat(512));
        assertTrue(validate(dto).isEmpty());
        // javascript:/data: 的协议拦截由 ContentMediaUrlsValidator 在 Controller 层负责（DTO 不再用 @Pattern）
        dto.setContentUrl("javascript:alert(1)");
        assertTrue(validate(dto).isEmpty(), "DTO 层不再做协议校验");
    }

    // ==================== #10 errandPublish ====================

    @Test
    @DisplayName("#10 跑腿发布-超长联系方式被拦截，费用0被拦截")
    void errandPublish_validation() {
        ErrandPublishDTO dto = new ErrandPublishDTO();
        dto.setOrderTitle("代取快递");
        dto.setOrderContent("菜鸟驿站");
        dto.setOrderCost(BigDecimal.ZERO);
        assertTrue(hasMessage(validate(dto), "跑腿费用必须大于0"));
        dto.setOrderCost(new BigDecimal("5.00"));
        dto.setOrderContact("1".repeat(51));
        assertTrue(hasMessage(validate(dto), "联系方式"));
        dto.setOrderContact("13812341234");
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #11 activity ====================

    @Test
    @DisplayName("#11 活动-负名额/过去截止时间被拦截")
    void activity_validation() {
        ActivityCreateDTO dto = new ActivityCreateDTO();
        dto.setTitle("夜跑");
        dto.setQuota(-5);
        assertTrue(hasMessage(validate(dto), "名额不能为负"));
        dto.setQuota(100);
        dto.setDeadline(LocalDateTime.now().minusDays(1));
        assertTrue(hasMessage(validate(dto), "报名截止时间必须是未来时间"));
        dto.setDeadline(LocalDateTime.now().plusDays(1));
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #12 commentPublish ====================

    @Test
    @DisplayName("#12 评论-超长回复昵称/越界标记被拦截")
    void commentPublish_validation() {
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("c1");
        dto.setCommentText("好的");
        dto.setReplyNickName("n".repeat(51));
        assertTrue(hasMessage(validate(dto), "回复昵称"));
        dto.setReplyNickName("张三");
        dto.setIsReply(5);
        assertTrue(hasMessage(validate(dto), "回复标记不合法"));
        dto.setIsReply(1);
        dto.setIsMain(2);
        assertTrue(hasMessage(validate(dto), "主评标记不合法"));
        dto.setIsMain(1);
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #13 secondhandPublish ====================

    @Test
    @DisplayName("#13 二手发布-价格超精度/超长联系方式的拦截与放行")
    void secondhandPublish_validation() {
        SecondhandPublishDTO dto = new SecondhandPublishDTO();
        dto.setTitle("吉他");
        dto.setContent("95新");
        dto.setPrice(0.0);
        assertTrue(hasMessage(validate(dto), "价格必须大于0"));
        dto.setPrice(12.345);
        assertTrue(hasMessage(validate(dto), "价格格式不合法"));
        dto.setPrice(88.50);
        dto.setContact("1".repeat(51));
        assertTrue(hasMessage(validate(dto), "联系方式"));
        dto.setContact("vx: abc123");
        assertTrue(validate(dto).isEmpty());
    }

    // ==================== #14 reviewDTO ====================

    @Test
    @DisplayName("#14 二手评价-role白名单/评分1-5被校验")
    void reviewDto_validation() throws Exception {
        Class<?> reviewDto = Class.forName("com.feige.web.controller.SecondhandController$ReviewDTO");
        Object dto = reviewDto.getDeclaredConstructor().newInstance();
        java.lang.reflect.Method setRole = reviewDto.getMethod("setRole", String.class);
        java.lang.reflect.Method setRating = reviewDto.getMethod("setRating", Integer.class);
        setRole.invoke(dto, "admin");
        assertTrue(hasMessage(validateRaw(dto), "角色仅允许"));
        setRole.invoke(dto, "buyer");
        setRating.invoke(dto, 6);
        assertTrue(hasMessage(validateRaw(dto), "评分范围1-5星"));
        setRating.invoke(dto, 5);
        assertTrue(validateRaw(dto).isEmpty());
    }

    /** 对任意对象做 jakarta 校验 */
    private static <T> Set<jakarta.validation.ConstraintViolation<T>> validateRaw(T dto) {
        @SuppressWarnings("unchecked")
        Set<jakarta.validation.ConstraintViolation<T>> violations =
                (Set<jakarta.validation.ConstraintViolation<T>>) (Set<?>) validator.validate(dto);
        return violations;
    }
}
