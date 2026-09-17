package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.RiderBalanceRecordMapper;
import com.feige.service.domain.errand.service.impl.RiderBalanceRecordServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * RiderBalanceRecordServiceImpl 覆盖补齐：流水保存、分页查询、
 * 收入汇总的 BigDecimal / 非 BigDecimal / null 处理
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class RiderBalanceRecordServiceImplTest extends MybatisPlusTestBase {

    @Mock private RiderBalanceRecordMapper mapper;

    private RiderBalanceRecordServiceImpl service() {
        return new RiderBalanceRecordServiceImpl(mapper);
    }

    @Test
    @DisplayName("save 应插入流水记录")
    void save_insertsRecord() {
        RiderBalanceRecord r = new RiderBalanceRecord();
        service().save(r);
        verify(mapper).insert(r);
    }

    @Test
    @DisplayName("pageByUser 应分页查询并按时间倒序")
    void pageByUser_success() {
        Page<RiderBalanceRecord> expected = new Page<>(1, 10);
        when(mapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(expected);
        Page<RiderBalanceRecord> result = service().pageByUser(1, 10, "rider1");
        assertSame(expected, result);
        verify(mapper).selectPage(any(Page.class), any(LambdaQueryWrapper.class));
    }

    @Test
    @DisplayName("sumIncomeByUser 返回 BigDecimal")
    void sumIncome_bigDecimal() {
        when(mapper.selectObjs(any())).thenReturn(List.of(new BigDecimal("88.50")));
        assertEquals(new BigDecimal("88.50"), service().sumIncomeByUser("rider1"));
    }

    @Test
    @DisplayName("sumIncomeByUser 返回其他数值类型应转换")
    void sumIncome_nonBigDecimalConverted() {
        when(mapper.selectObjs(any())).thenReturn(List.of(Double.valueOf(66.25)));
        assertEquals(new BigDecimal("66.25"), service().sumIncomeByUser("rider1"));
    }

    @Test
    @DisplayName("sumIncomeByUser 无结果返回 0")
    void sumIncome_emptyReturnsZero() {
        when(mapper.selectObjs(any())).thenReturn(List.of());
        assertEquals(BigDecimal.ZERO, service().sumIncomeByUser("rider1"));
    }
}
