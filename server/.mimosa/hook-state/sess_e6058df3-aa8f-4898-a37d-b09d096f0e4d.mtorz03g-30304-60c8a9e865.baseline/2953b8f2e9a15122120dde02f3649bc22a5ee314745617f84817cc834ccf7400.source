package com.feige.service;

import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T2.2: 虚拟支付合规服务单元测试
 */
@Tag("unit")
@DisplayName("T2.2: VirtualPaymentComplianceService 虚拟支付合规")
class VirtualPaymentComplianceServiceUnitTest {

    private final VirtualPaymentComplianceService service = new VirtualPaymentComplianceService();

    @Nested
    @DisplayName("isVirtual 虚拟商品判定")
    class IsVirtualTests {

        @Test
        @DisplayName("VIP是虚拟商品")
        void vip_isVirtual() {
            assertTrue(service.isVirtual("vip"));
        }

        @Test
        @DisplayName("AI积分是虚拟商品")
        void aiToken_isVirtual() {
            assertTrue(service.isVirtual("ai_token"));
        }

        @Test
        @DisplayName("赞赏是虚拟商品")
        void admire_isVirtual() {
            assertTrue(service.isVirtual("admire"));
        }

        @Test
        @DisplayName("二手不是虚拟商品")
        void secondhand_notVirtual() {
            assertFalse(service.isVirtual("secondhand"));
        }

        @Test
        @DisplayName("跑腿不是虚拟商品")
        void errand_notVirtual() {
            assertFalse(service.isVirtual("errand"));
        }
    }

    @Nested
    @DisplayName("getPaymentChannel 支付通道路由")
    class GetPaymentChannelTests {

        @Test
        @DisplayName("虚拟商品路由到virtual通道")
        void virtualProduct_routesToVirtual() {
            assertEquals("virtual", service.getPaymentChannel("vip"));
            assertEquals("virtual", service.getPaymentChannel("ai_token"));
            assertEquals("virtual", service.getPaymentChannel("admire"));
        }

        @Test
        @DisplayName("实物商品路由到physical通道")
        void physicalProduct_routesToPhysical() {
            assertEquals("physical", service.getPaymentChannel("secondhand"));
            assertEquals("physical", service.getPaymentChannel("errand"));
            assertEquals("physical", service.getPaymentChannel("party"));
        }

        @Test
        @DisplayName("未知bizType默认路由到physical通道")
        void unknownBizType_routesToPhysical() {
            assertEquals("physical", service.getPaymentChannel("unknown"));
        }
    }

    @Nested
    @DisplayName("isPhysical 实物商品判定")
    class IsPhysicalTests {

        @Test
        @DisplayName("二手是实物商品")
        void secondhand_isPhysical() {
            assertTrue(service.isPhysical("secondhand"));
        }

        @Test
        @DisplayName("跑腿是实物商品")
        void errand_isPhysical() {
            assertTrue(service.isPhysical("errand"));
        }

        @Test
        @DisplayName("组局是实物商品")
        void party_isPhysical() {
            assertTrue(service.isPhysical("party"));
        }

        @Test
        @DisplayName("VIP不是实物商品")
        void vip_notPhysical() {
            assertFalse(service.isPhysical("vip"));
        }
    }

    @Nested
    @DisplayName("边界场景")
    class EdgeCaseTests {

        @Test
        @DisplayName("null bizType 既不是虚拟也不是实物")
        void nullBizType_neitherVirtualNorPhysical() {
            assertFalse(service.isVirtual(null));
            assertFalse(service.isPhysical(null));
        }

        @Test
        @DisplayName("空字符串 bizType 既不是虚拟也不是实物")
        void emptyBizType_neither() {
            assertFalse(service.isVirtual(""));
            assertFalse(service.isPhysical(""));
            assertEquals("physical", service.getPaymentChannel(""));
        }

        @Test
        @DisplayName("大小写敏感-VIP大写不匹配虚拟商品")
        void caseSensitive_uppercaseNotMatched() {
            assertFalse(service.isVirtual("VIP"));
            assertFalse(service.isVirtual("AI_TOKEN"));
            assertFalse(service.isVirtual("ADMIRE"));
        }

        @Test
        @DisplayName("虚拟和实物判定互斥")
        void virtualAndPhysicalAreMutuallyExclusive() {
            for (String virtual : List.of("vip", "ai_token", "admire")) {
                assertTrue(service.isVirtual(virtual));
                assertFalse(service.isPhysical(virtual));
            }
            for (String physical : List.of("secondhand", "errand", "party")) {
                assertFalse(service.isVirtual(physical));
                assertTrue(service.isPhysical(physical));
            }
        }
    }
}
