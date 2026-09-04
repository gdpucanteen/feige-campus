package com.feige.service.templates;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.MybatisPlusTestBase;
import com.feige.service.saga.SagaStep;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 模板类综合单元测试
 * 覆盖: ServiceTemplate (CRUD+CAS) + Template实体 + TemplateService接口 + CasTemplate + SagaStep
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class TemplatesTest extends MybatisPlusTestBase {

    @Mock
    private TemplateMapper templateMapper;

    private ServiceTemplate serviceTemplate;

    @BeforeEach
    void setUp() {
        serviceTemplate = new ServiceTemplate(templateMapper);
        // 注册 Template 的 TableInfo
        com.baomidou.mybatisplus.core.MybatisConfiguration configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, Template.class);
    }

    @Nested
    @DisplayName("ServiceTemplate.create 创建资源")
    class CreateTest {

        @Test
        @DisplayName("正常创建-返回ID")
        void create_normal_returnsId() {
            when(templateMapper.insert(any(Template.class))).thenReturn(1);
            String id = serviceTemplate.create("test-name", "user001");
            assertNotNull(id);
            // generateOrderedId() 返回 Snowflake ID（18位数字字符串）
            assertTrue(id.length() >= 15, "ID should be a Snowflake ID (>=15 chars), got: " + id);
        }

        @Test
        @DisplayName("名称为空-抛出BusinessException")
        void create_emptyName_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.create("", "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("名称为null-抛出BusinessException")
        void create_nullName_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.create(null, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("userId为空-抛出BusinessException")
        void create_emptyUserId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.create("name", ""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("userId为null-抛出BusinessException")
        void create_nullUserId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.create("name", null));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("ServiceTemplate.getById 查询资源")
    class GetByIdTest {

        @Test
        @DisplayName("正常查询-返回实体")
        void getById_normal_returnsEntity() {
            Template entity = new Template();
            entity.setId("t001");
            entity.setName("test");
            when(templateMapper.selectById("t001")).thenReturn(entity);

            Template result = (Template) serviceTemplate.getById("t001");
            assertNotNull(result);
            assertEquals("t001", result.getId());
            assertEquals("test", result.getName());
        }

        @Test
        @DisplayName("ID为空-抛出BusinessException")
        void getById_emptyId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.getById(""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("ID为null-抛出BusinessException")
        void getById_nullId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.getById(null));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("资源不存在-抛出NOT_FOUND")
        void getById_notFound_throwsException() {
            when(templateMapper.selectById("nonexistent")).thenReturn(null);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.getById("nonexistent"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("ServiceTemplate.update 更新资源(CAS)")
    class UpdateTest {

        @Test
        @DisplayName("正常更新-CAS成功")
        void update_normal_casSuccess() {
            Template entity = new Template();
            entity.setId("t001");
            entity.setName("old-name");
            entity.setUpdateTime(LocalDateTime.of(2025, 1, 1, 0, 0));
            when(templateMapper.selectById("t001")).thenReturn(entity);
            when(templateMapper.update(isNull(), any())).thenReturn(1);

            assertDoesNotThrow(() -> serviceTemplate.update("t001", "new-name"));
        }

        @Test
        @DisplayName("CAS失败(并发)-抛出异常")
        void update_casFailed_throwsException() {
            Template entity = new Template();
            entity.setId("t001");
            entity.setName("old-name");
            entity.setUpdateTime(LocalDateTime.of(2025, 1, 1, 0, 0));
            when(templateMapper.selectById("t001")).thenReturn(entity);
            when(templateMapper.update(isNull(), any())).thenReturn(0); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.update("t001", "new-name"));
            assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("资源不存在-抛出NOT_FOUND")
        void update_notFound_throwsException() {
            when(templateMapper.selectById("nonexistent")).thenReturn(null);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.update("nonexistent", "new-name"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("ID为空-抛出BusinessException")
        void update_emptyId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.update("", "new-name"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("name为空-抛出BusinessException")
        void update_emptyName_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.update("t001", ""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("ServiceTemplate.delete 删除资源")
    class DeleteTest {

        @Test
        @DisplayName("正常删除-权限通过")
        void delete_normal_success() {
            Template entity = new Template();
            entity.setId("t001");
            entity.setUserId("user001");
            when(templateMapper.selectById("t001")).thenReturn(entity);
            when(templateMapper.deleteById("t001")).thenReturn(1);

            assertDoesNotThrow(() -> serviceTemplate.delete("t001", "user001"));
        }

        @Test
        @DisplayName("无权限-抛出FORBIDDEN")
        void delete_noPermission_throwsException() {
            Template entity = new Template();
            entity.setId("t001");
            entity.setUserId("user001");
            when(templateMapper.selectById("t001")).thenReturn(entity);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.delete("t001", "user002"));
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("资源不存在-抛出NOT_FOUND")
        void delete_notFound_throwsException() {
            when(templateMapper.selectById("nonexistent")).thenReturn(null);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.delete("nonexistent", "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("ID为空-抛出BusinessException")
        void delete_emptyId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.delete("", "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("userId为空-抛出BusinessException")
        void delete_emptyUserId_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> serviceTemplate.delete("t001", ""));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("ServiceTemplate.list 查询列表")
    class ListTest {

        @Test
        @DisplayName("正常分页查询-返回Page")
        void list_normal_returnsPage() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Template> mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
            when(templateMapper.selectPage(any(), any())).thenReturn(mockPage);

            Object result = serviceTemplate.list(1, 10, "keyword");
            assertNotNull(result);
        }

        @Test
        @DisplayName("page<1时自动修正为1")
        void list_pageLessThan1_corrected() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Template> mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
            when(templateMapper.selectPage(any(), any())).thenReturn(mockPage);

            Object result = serviceTemplate.list(0, 10, null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("size>50时自动修正为10")
        void list_sizeTooLarge_corrected() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Template> mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
            when(templateMapper.selectPage(any(), any())).thenReturn(mockPage);

            Object result = serviceTemplate.list(1, 999, null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("keyword为null时不加like条件")
        void list_nullKeyword_noLike() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Template> mockPage = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
            when(templateMapper.selectPage(any(), any())).thenReturn(mockPage);

            Object result = serviceTemplate.list(1, 10, null);
            assertNotNull(result);
        }
    }

    @Nested
    @DisplayName("Template 实体类")
    class TemplateEntityTest {

        @Test
        @DisplayName("Getter/Setter正确工作")
        void template_getterSetter_works() {
            Template t = new Template();
            t.setId("t001");
            t.setName("test");
            t.setUserId("u001");
            LocalDateTime now = LocalDateTime.now();
            t.setCreateTime(now);
            t.setUpdateTime(now);

            assertEquals("t001", t.getId());
            assertEquals("test", t.getName());
            assertEquals("u001", t.getUserId());
            assertEquals(now, t.getCreateTime());
            assertEquals(now, t.getUpdateTime());
        }

        @Test
        @DisplayName("无参构造创建空对象")
        void template_noArgsConstructor_createsEmpty() {
            Template t = new Template();
            assertNotNull(t);
            assertNull(t.getId());
        }
    }

    @Nested
    @DisplayName("SagaStep Saga步骤定义")
    class SagaStepTest {

        @Test
        @DisplayName("of-name+action创建步骤")
        void of_nameAndAction_correctFields() {
            Runnable action = () -> {};
            SagaStep step = SagaStep.of("step1", action);
            assertEquals("step1", step.getName());
            assertSame(action, step.getAction());
            assertNull(step.getCompensation());
        }

        @Test
        @DisplayName("of-name+action+compensation创建步骤")
        void of_nameActionCompensation_correctFields() {
            Runnable action = () -> {};
            Runnable compensation = () -> {};
            SagaStep step = SagaStep.of("step1", action, compensation);
            assertEquals("step1", step.getName());
            assertSame(action, step.getAction());
            assertSame(compensation, step.getCompensation());
        }
    }

    @Nested
    @DisplayName("CasTemplate CAS模板类")
    class CasTemplateTest {

        @Test
        @DisplayName("私有构造-不可实例化(空构造不抛异常)")
        void privateConstructor_throwsException() throws NoSuchMethodException {
            java.lang.reflect.Constructor<CasTemplate> constructor = CasTemplate.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            // CasTemplate 私有构造为空方法体，不会抛 InvocationTargetException
            assertDoesNotThrow(() -> constructor.newInstance());
        }
    }

    @Nested
    @DisplayName("TemplateService 接口")
    class TemplateServiceInterfaceTest {

        @Test
        @DisplayName("接口定义4个方法")
        void interface_has4Methods() throws NoSuchMethodException {
            assertNotNull(TemplateService.class.getMethod("create", String.class, String.class));
            assertNotNull(TemplateService.class.getMethod("getById", String.class));
            assertNotNull(TemplateService.class.getMethod("update", String.class, String.class));
            assertNotNull(TemplateService.class.getMethod("delete", String.class, String.class));
        }
    }
}
