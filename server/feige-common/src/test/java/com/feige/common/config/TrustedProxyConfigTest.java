package com.feige.common.config;

import com.feige.common.utils.ClientIpUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TrustedProxyConfigTest {
    private final Set<String> originalPrefixes =
            (Set<String>) ReflectionTestUtils.getField(ClientIpUtils.class, "trustedProxyPrefixes");

    @AfterEach
    void restorePrefixes() {
        ReflectionTestUtils.setField(ClientIpUtils.class, "trustedProxyPrefixes", originalPrefixes);
    }

    @Test
    void init_withConfiguredPrefixes_updatesClientIpTrustPolicy() {
        TrustedProxyConfig config = new TrustedProxyConfig();
        ReflectionTestUtils.setField(config, "trustedProxyPrefixes", "198.51.100., 203.0.113.");

        config.init();

        assertTrue(ClientIpUtils.isTrustedProxy("198.51.100.9"));
        assertTrue(ClientIpUtils.isTrustedProxy("203.0.113.9"));
        assertFalse(ClientIpUtils.isTrustedProxy("127.0.0.1"));
    }

    @Test
    void init_withoutConfiguredPrefixes_preservesExistingPolicy() {
        ClientIpUtils.setTrustedProxyPrefixes("198.51.100.");
        TrustedProxyConfig config = new TrustedProxyConfig();
        ReflectionTestUtils.setField(config, "trustedProxyPrefixes", "");

        config.init();

        assertTrue(ClientIpUtils.isTrustedProxy("198.51.100.9"));
        assertFalse(ClientIpUtils.isTrustedProxy("127.0.0.1"));
    }
}
