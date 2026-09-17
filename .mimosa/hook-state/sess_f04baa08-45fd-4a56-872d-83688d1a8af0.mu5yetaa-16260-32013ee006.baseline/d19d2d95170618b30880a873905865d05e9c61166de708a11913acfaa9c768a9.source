package com.feige.web.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * P1新增: WalletController 集成测试
 * 覆盖: 余额查询/提现校验/流水查询/管理员调整权限/收益排行
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Tag("integration")
class WalletControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("获取余额-未认证应拒绝403")
    void testGetBalanceWithoutAuth() throws Exception {
        mockMvc.perform(get("/v1/wallet/balance"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("提现-未认证应拒绝403")
    void testWithdrawWithoutAuth() throws Exception {
        mockMvc.perform(post("/v1/wallet/withdraw")
                        .param("amount", "100"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("余额流水-未认证应拒绝403")
    void testGetRecordsWithoutAuth() throws Exception {
        mockMvc.perform(get("/v1/wallet/records"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("管理员调整余额-未认证应拒绝403")
    void testAdjustBalanceWithoutAuth() throws Exception {
        mockMvc.perform(put("/v1/wallet/adjust")
                        .param("targetUserId", "u001")
                        .param("amount", "50"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("收益排行-未认证应拒绝403")
    void testProfitRankingWithoutAuth() throws Exception {
        mockMvc.perform(get("/v1/wallet/profit-ranking"))
                .andExpect(status().isForbidden());
    }
}
