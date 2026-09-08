package com.feige.service.config;

import com.feige.service.domain.user.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class BusinessGaugeUpdaterTest {

    @Test
    void updateGaugesCountsRefreshTokensWithScanAndClosesCursor() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        BusinessMetrics businessMetrics = mock(BusinessMetrics.class);
        @SuppressWarnings("unchecked")
        Cursor<String> cursor = mock(Cursor.class);

        when(userMapper.selectCount(null)).thenReturn(7L);
        when(redisTemplate.scan(any())).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, true, false);

        new BusinessGaugeUpdater(userMapper, redisTemplate, businessMetrics).updateGauges();

        verify(redisTemplate).scan(any());
        verify(redisTemplate, never()).keys(anyString());
        verify(cursor, times(2)).next();
        verify(cursor).close();
        verify(businessMetrics).updateTotalUsersCount(7L);
        verify(businessMetrics).updateActiveUsersCount(2L);
    }

    @Test
    void updateGaugesUsesDatabaseFallbackWhenRedisScanIsUnavailable() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        BusinessMetrics businessMetrics = mock(BusinessMetrics.class);
        when(userMapper.selectCount(isNull())).thenReturn(11L);
        when(userMapper.selectCount(argThat(query -> query != null))).thenReturn(4L);
        doThrow(new IllegalStateException("redis unavailable")).when(redisTemplate).scan(any());

        new BusinessGaugeUpdater(userMapper, redisTemplate, businessMetrics).updateGauges();

        verify(businessMetrics).updateTotalUsersCount(11L);
        verify(businessMetrics).updateActiveUsersCount(4L);
    }

    @Test
    void updateGaugesSkipsMissingTotalAndClosesAnEmptyScanCursor() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        BusinessMetrics businessMetrics = mock(BusinessMetrics.class);
        @SuppressWarnings("unchecked")
        Cursor<String> cursor = mock(Cursor.class);
        when(userMapper.selectCount(isNull())).thenReturn(null);
        when(redisTemplate.scan(any())).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(false);

        new BusinessGaugeUpdater(userMapper, redisTemplate, businessMetrics).updateGauges();

        verify(businessMetrics, never()).updateTotalUsersCount(anyLong());
        verify(businessMetrics).updateActiveUsersCount(0L);
        verify(cursor).close();
    }

    @Test
    void updateGaugesContainsRedisAndFallbackDatabaseFailures() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        BusinessMetrics businessMetrics = mock(BusinessMetrics.class);
        doThrow(new IllegalStateException("database unavailable"))
                .when(userMapper).selectCount(any());
        doThrow(new IllegalStateException("redis unavailable")).when(redisTemplate).scan(any());

        assertDoesNotThrow(() -> new BusinessGaugeUpdater(userMapper, redisTemplate, businessMetrics).updateGauges());

        verifyNoInteractions(businessMetrics);
    }
}
