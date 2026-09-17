package com.feige.web.controller;

import com.feige.service.config.DynamicPayConfigManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.io.BufferedReader;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * PayCallbackHelper.readBody：Content-Length 校验/逐行读取/超长保护 全分支
 */
class PayCallbackHelperCoverage2Test {

    @Mock private HttpServletRequest request;
    @Mock private DynamicPayConfigManager dynamicPayConfigManager;

    private PayCallbackHelper helper;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        helper = new PayCallbackHelper(dynamicPayConfigManager, new ObjectMapper());
    }

    @Test
    void readBody_branches() throws Exception {
        // Content-Length 超限 → 抛
        when(request.getContentLength()).thenReturn(1024 * 1024 + 1);
        assertThrows(IllegalArgumentException.class, () -> helper.readBody(request));

        // 正常读取多行
        when(request.getContentLength()).thenReturn(-1);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader("line1\nline2")));
        assertEquals("line1\nline2", helper.readBody(request));

        // 读取过程中超限 → 抛
        String big = "x".repeat(1024 * 1024 + 10);
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(big)));
        assertThrows(IllegalArgumentException.class, () -> helper.readBody(request));
    }
}
