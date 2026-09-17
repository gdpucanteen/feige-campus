package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Content;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EsSearchServiceCoverageTest {
    private OkHttpClient httpClient;
    private EsSearchServiceImpl service;

    @BeforeEach
    void setUp() {
        httpClient = mock(OkHttpClient.class);
        service = new EsSearchServiceImpl(new ObjectMapper(), httpClient);
        ReflectionTestUtils.setField(service, "enabled", false);
        ReflectionTestUtils.setField(service, "scheme", "http");
        ReflectionTestUtils.setField(service, "host", "localhost");
        ReflectionTestUtils.setField(service, "port", 9200);
    }

    @Test
    void disabledElasticsearchReturnsSafeEmptyResultsAndSkipsHttp() {
        Content content = new Content().setContentId("c1");

        assertFalse(service.isAvailable());
        assertTrue(service.search("keyword", 1, 0, 20, null).isEmpty());
        assertTrue(service.suggest("pre", 1).isEmpty());
        assertTrue(service.searchSecondhand("book", 1, 0, 20).isEmpty());
        service.indexContent(content);
        service.batchIndex(List.of(content));
        service.deleteContent("c1");
        service.indexSecondhand(new com.feige.service.domain.trade.entity.Secondhand());
        service.deleteSecondhand("s1");

        verifyNoInteractions(httpClient);
    }

    @Test
    void availabilityFailureIsReportedAsUnavailable() throws Exception {
        ReflectionTestUtils.setField(service, "enabled", true);
        when(httpClient.newCall(any())).thenThrow(new IllegalStateException("connection refused"));

        assertFalse(service.isAvailable());
        verify(httpClient).newCall(any());
    }
}
