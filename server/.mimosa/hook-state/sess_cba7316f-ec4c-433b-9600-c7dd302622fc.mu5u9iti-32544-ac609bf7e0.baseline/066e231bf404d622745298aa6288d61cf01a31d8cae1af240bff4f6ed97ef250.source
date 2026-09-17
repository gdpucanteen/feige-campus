package com.feige.common.utils;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientIpUtilsAdditionalTest {

    @AfterEach
    void restoreDefaultProxyPrefixes() {
        ClientIpUtils.setTrustedProxyPrefixes("172.16.,172.17.,172.18.,172.19.,172.20.,172.21.,172.22.,172.23.,172.24.,172.25.,172.26.,172.27.,172.28.,172.29.,172.30.,172.31.,10.,192.168.,127.,::1,0:0:0:0:0:0:0:1");
    }

    @Test
    void setTrustedProxyPrefixes_trimsAndIgnoresBlankEntries() {
        ClientIpUtils.setTrustedProxyPrefixes(" 198.51.100., , 10. ");

        assertTrue(ClientIpUtils.isTrustedProxy("198.51.100.7"));
        assertTrue(ClientIpUtils.isTrustedProxy("10.1.2.3"));
        assertFalse(ClientIpUtils.isTrustedProxy("192.168.1.5"));
    }

    @Test
    void setTrustedProxyPrefixes_blankLeavesExistingConfiguration() {
        ClientIpUtils.setTrustedProxyPrefixes("198.51.100.");

        ClientIpUtils.setTrustedProxyPrefixes("   ");

        assertTrue(ClientIpUtils.isTrustedProxy("198.51.100.7"));
    }

    @Test
    void getClientIp_untrustedRemoteIgnoresForwardedHeaders() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("198.51.100.8");
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.4");
        when(request.getHeader("X-Real-IP")).thenReturn("203.0.113.5");

        assertEquals("198.51.100.8", ClientIpUtils.getClientIp(request));
    }

    @Test
    void getClientIp_trustedRemoteWithUnknownHeadersFallsBackToRemote() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(request.getHeader("X-Forwarded-For")).thenReturn("unknown");
        when(request.getHeader("X-Real-IP")).thenReturn("unknown");

        assertEquals("127.0.0.1", ClientIpUtils.getClientIp(request));
    }

    @Test
    void getClientIp_nullRemoteAddressReturnsUnknown() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn(null);

        assertEquals("unknown", ClientIpUtils.getClientIp(request));
    }
}
