package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.mapper.InformMapper;
import com.feige.service.domain.content.service.impl.InformServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 举报服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - submitInform: 字段初始化+保存
 *  - handleInform: 状态合法性校验/不存在校验/CAS防重复处理
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class InformServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private InformMapper informMapper;

    private InformServiceImpl informService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.reset(informMapper);
        informService = new InformServiceImpl();
        ReflectionTestUtils.setField(informService, "baseMapper", informMapper);
    }

    // ==================== submitInform ====================

    @Test
    @DisplayName("submitInform-正常提交: 生成ID+设置待处理状态")
    void submitInform_normal_success() {
        Inform inform = new Inform();
        inform.setTargetId("content001");
        inform.setUserId("user001");

        when(informMapper.insert(any(Inform.class))).thenReturn(1);

        assertDoesNotThrow(() -> informService.submitInform(inform));
        assertNotNull(inform.getInformId());
        assertEquals(0, inform.getState());
        assertNotNull(inform.getCreateTime());
        verify(informMapper).insert(any(Inform.class));
    }

    // ==================== handleInform ====================

    @Test
    @DisplayName("handleInform-无效状态(0/3/-1)时抛出异常")
    void handleInform_invalidState_throwsException() {
        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", 3, "admin001"));
        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", -1, "admin001"));
        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", 0, "admin001")); // 0=待处理不是有效目标状态
    }

    @Test
    @DisplayName("handleInform-举报记录不存在时抛出异常")
    void handleInform_notFound_throwsException() {
        when(informMapper.selectById("inform001")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", 1, "admin001"));
    }

    @Test
    @DisplayName("handleInform-正常处理: CAS更新成功")
    void handleInform_normal_success() {
        Inform inform = new Inform();
        inform.setInformId("inform001");
        inform.setState(0);

        when(informMapper.selectById("inform001")).thenReturn(inform);
        when(informMapper.update(isNull(), any())).thenReturn(1);

        assertDoesNotThrow(() -> informService.handleInform("inform001", 1, "admin001"));
        verify(informMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("handleInform-已处理记录不可重复操作")
    void handleInform_alreadyProcessed_throwsException() {
        Inform inform = new Inform();
        inform.setInformId("inform001");
        inform.setState(1); // 已处理

        when(informMapper.selectById("inform001")).thenReturn(inform);

        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", 2, "admin001"));
    }

    @Test
    @DisplayName("handleInform-CAS并发竞争失败时抛出异常")
    void handleInform_casFailed_throwsException() {
        Inform inform = new Inform();
        inform.setInformId("inform001");
        inform.setState(0); // 待处理，但CAS竞争失败

        when(informMapper.selectById("inform001")).thenReturn(inform);
        when(informMapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class,
                () -> informService.handleInform("inform001", 1, "admin001"));
    }
}
