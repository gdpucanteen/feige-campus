package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.mapper.SensitiveWordMapper;
import com.feige.service.domain.content.service.impl.SensitiveWordServiceImpl;
import com.feige.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SensitiveWordServiceImplTest extends MybatisPlusTestBase {

    @Mock
    private SensitiveWordMapper mapper;

    private SensitiveWordServiceImpl service;

    @BeforeAll
    void initSensitiveWordTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), SensitiveWord.class);
    }

    @BeforeEach
    void setUp() {
        service = spy(new SensitiveWordServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void getEnabledWordsFiltersBlankWords() {
        doReturn(List.of(new SensitiveWord().setWord(" violence "), new SensitiveWord().setWord(" "), new SensitiveWord().setWord(null)))
                .when(service).list(any(Wrapper.class));

        assertEquals(List.of(" violence "), service.getEnabledWords());
        verify(service).list(any(Wrapper.class));
    }

    @Test
    void pageWordsReturnsPageAndAcceptsOptionalFilters() {
        Page<SensitiveWord> expected = new Page<>(2, 10);
        doReturn(expected).when(service).page(any(Page.class), any());

        Page<SensitiveWord> actual = service.pageWords(2, 10, "politics", 0, "bad");

        assertSame(expected, actual);
        verify(service).page(any(Page.class), any());
    }

    @Test
    void addWordRejectsBlankAndDefaultsOptionalFields() {
        SensitiveWord blank = new SensitiveWord().setWord("   ");
        assertThrows(BusinessException.class, () -> service.addWord(blank));
        verify(service, never()).save(any());

        SensitiveWord valid = new SensitiveWord().setWord("bad");
        doReturn(true).when(service).save(valid);
        service.addWord(valid);
        assertEquals(0, valid.getState());
        assertEquals("other", valid.getCategory());
        assertNotNull(valid.getCreateTime());
        assertNotNull(valid.getUpdateTime());
        verify(service).save(valid);
    }

    @Test
    void updateAndDeleteDelegateWithIdentifiers() {
        SensitiveWord word = new SensitiveWord().setWord("new");
        doReturn(true).when(service).updateById(word);
        service.updateWord("42", word);
        assertEquals("42", word.getId());
        assertNotNull(word.getUpdateTime());
        verify(service).updateById(word);

        doReturn(true).when(service).removeById("42");
        service.deleteWord("42");
        verify(service).removeById("42");
    }

    @Test
    void batchImportSkipsBlankWordsAndCountsSuccessfulSaves() {
        doReturn(true).doThrow(new RuntimeException("duplicate")).when(service).save(any(SensitiveWord.class));

        int count = service.batchImport(List.of(" first ", "  ", "second"), "");

        assertEquals(1, count);
        verify(service, times(2)).save(any(SensitiveWord.class));
    }

    @Test
    void batchImportReturnsZeroForNullOrEmptyInput() {
        assertEquals(0, service.batchImport(null, "cat"));
        assertEquals(0, service.batchImport(List.of(), "cat"));
        verify(service, never()).save(any());
    }
}
