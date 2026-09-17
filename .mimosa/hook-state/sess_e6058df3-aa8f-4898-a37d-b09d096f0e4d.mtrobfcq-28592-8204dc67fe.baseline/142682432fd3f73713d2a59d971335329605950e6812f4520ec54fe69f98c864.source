package com.feige.service;

import com.feige.service.config.ShedLockConfig;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class ShedLockConfigCoverageTest {
    @Test
    void lockProvider_buildsRedisLockProvider() {
        ShedLockConfig config = new ShedLockConfig();
        LockProvider provider = config.lockProvider(mock(RedisConnectionFactory.class));
        assertNotNull(provider);
    }
}
