package com.feige.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.trade.entity.Secondhand;
import okhttp3.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EsSearchServiceImplTest {
    private static final MediaType JSON = MediaType.parse("application/json");

    @Test
    void disabledServiceDoesNotCallHttp() {
        RecordingTransport transport = new RecordingTransport();
        EsSearchServiceImpl service = service(transport, false);

        assertFalse(service.isAvailable());
        service.indexContent(new Content().setContentId("c1"));
        assertTrue(transport.requests.isEmpty());
    }

    @Test
    void healthFailureMakesServiceUnavailable() {
        RecordingTransport transport = new RecordingTransport();
        transport.healthCode = 503;
        EsSearchServiceImpl service = service(transport, true);

        assertFalse(service.isAvailable());
        assertEquals("/_cluster/health", transport.requests.get(0).url().encodedPath());
    }

    @Test
    void healthSuccessCreatesMissingContentIndexAndUsesBasicAuth() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        transport.contentHeadCode = 404;
        EsSearchServiceImpl service = service(transport, true);

        assertTrue(service.isAvailable());
        assertEquals(3, transport.requests.size());
        assertEquals("HEAD", transport.requests.get(1).method());
        assertEquals("PUT", transport.requests.get(2).method());
        assertEquals("Basic dXNlcjpwYXNz", transport.requests.get(0).header("Authorization"));
        String mapping = transport.requestBody(2);
        assertTrue(mapping.contains("titleSuggest"));
        assertTrue(mapping.contains("completion"));
        assertTrue(service.isAvailable());
        assertEquals(4, transport.requests.size(), "mapping check is cached, only health is repeated");
    }

    @Test
    void indexContentSendsMappedDocumentAndHandlesEmptyTitle() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        EsSearchServiceImpl service = service(transport, true);
        Content content = new Content().setContentId("c/1").setTitle("A title")
                .setContentText("<b>hello</b>").setUserId("u1").setPlateId("p1")
                .setSchoolId(7).setContentState(0).setUpNum(4)
                .setCreateTime(LocalDateTime.of(2025, 1, 2, 3, 4, 5));

        service.indexContent(content);
        assertEquals("PUT", transport.last().method());
        assertTrue(transport.last().url().encodedPath().contains("/feige_content/_doc/c"));
        JsonNode document = new ObjectMapper().readTree(transport.requestBody(transport.requests.size() - 1));
        assertEquals("A title", document.get("title").asText());
        assertEquals("A title", document.get("titleSuggest").get("input").get(0).asText());

        service.indexContent(new Content().setContentId("c2").setTitle(""));
        assertFalse(transport.requestBody(transport.requests.size() - 1).contains("titleSuggest"));
    }

    @Test
    void batchIndexUsesBulkAndEmptyListDoesNotPost() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        EsSearchServiceImpl service = service(transport, true);

        service.batchIndex(List.of());
        assertFalse(transport.requests.stream().anyMatch(r -> r.url().encodedPath().endsWith("/_bulk")));

        Content first = new Content().setContentId("c1").setTitle("one").setContentText("<i>x</i>");
        Content second = new Content().setContentId("c2").setTitle(null).setContentText("<script>x</script>safe");
        service.batchIndex(List.of(first, second));
        Request bulk = transport.requests.stream().filter(r -> r.url().encodedPath().endsWith("/_bulk")).findFirst().orElseThrow();
        assertEquals("POST", bulk.method());
        String body = transport.requestBody(bulk);
        assertEquals(4, body.lines().count());
        assertTrue(body.contains("\"_id\":\"c1\""));
        assertFalse(body.contains("<script>"));
    }

    @Test
    void batchIndexPreservesUsableDocumentsWhenBulkEndpointFails() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        transport.defaultCode = 503;
        EsSearchServiceImpl service = service(transport, true);
        Content content = new Content().setContentId("c1").setTitle(null).setContentText(null);

        service.batchIndex(List.of(content));

        Request bulk = transport.requests.stream()
                .filter(request -> request.url().encodedPath().endsWith("/_bulk"))
                .findFirst().orElseThrow();
        String body = transport.requestBody(bulk);
        assertTrue(body.contains("\"title\":\"\""));
        assertTrue(body.contains("\"contentText\":\"\""));
        assertFalse(body.contains("titleSuggest"));
    }

    @Test
    void batchIndexFallsBackToIndividualDocumentsAfterBulkTransportFailure() {
        RecordingTransport transport = new RecordingTransport();
        transport.failPath = "/feige_content/_bulk";
        EsSearchServiceImpl service = service(transport, true);

        service.batchIndex(List.of(
                new Content().setContentId("first").setTitle("First"),
                new Content().setContentId("second").setTitle("Second")));

        assertEquals(2, transport.requests.stream()
                .filter(request -> request.method().equals("PUT")
                        && request.url().encodedPath().contains("/_doc/"))
                .count());
    }

    @Test
    void deleteContentAndSecondhandAreBestEffort() {
        RecordingTransport transport = new RecordingTransport();
        transport.defaultCode = 500;
        EsSearchServiceImpl service = service(transport, true);

        assertDoesNotThrow(() -> service.deleteContent("c1"));
        assertDoesNotThrow(() -> service.deleteSecondhand("i1"));
        assertTrue(transport.requests.stream().anyMatch(r -> r.method().equals("DELETE")));
    }

    @Test
    void indexingAndDeletingAreBestEffortWhenTransportThrows() {
        RecordingTransport transport = new RecordingTransport();
        transport.failPath = "/feige_content/_doc/c1";
        EsSearchServiceImpl service = service(transport, true);

        assertDoesNotThrow(() -> service.indexContent(new Content().setContentId("c1")));
        assertDoesNotThrow(() -> service.deleteContent("c1"));
        assertEquals(2, transport.requests.stream()
                .filter(request -> request.url().encodedPath().equals("/feige_content/_doc/c1"))
                .count());
    }

    @Test
    void searchBuildsBoundedFilteredQueryAndParsesSources() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        transport.searchBody = "{\"hits\":{\"hits\":[{\"_source\":{\"contentId\":\"c1\",\"title\":\"Title\",\"schoolId\":7}}]}}";
        EsSearchServiceImpl service = service(transport, true);

        List<Content> results = service.search("campus", 7, -2, 999, 30);
        assertEquals(1, results.size());
        assertEquals("c1", results.get(0).getContentId());
        Request request = transport.last();
        JsonNode query = new ObjectMapper().readTree(transport.requestBody(request));
        assertEquals(0, query.get("from").asInt());
        assertEquals(100, query.get("size").asInt());
        assertEquals("campus", query.at("/query/bool/must/0/multi_match/query").asText());
        assertEquals(3, query.at("/query/bool/filter").size());
    }

    @Test
    void searchHandlesEmptyAndMalformedResponses() {
        RecordingTransport transport = new RecordingTransport();
        EsSearchServiceImpl service = service(transport, true);
        transport.searchBody = "{\"hits\":null}";
        assertTrue(service.search("", 0, 0, 10, null).isEmpty());
        transport.searchBody = "not-json";
        assertTrue(service.search("x", 1, 0, 10, null).isEmpty());
        transport.searchCode = 503;
        assertTrue(service.search("x", 1, 0, 10, null).isEmpty());
    }

    @Test
    void suggestParsesSourceAndTextOptionsAndDegradesOnMalformedResponse() {
        RecordingTransport transport = new RecordingTransport();
        transport.searchBody = "{\"suggest\":{\"title-suggest\":[{\"options\":[{\"_source\":{\"title\":\"From source\"}},{\"text\":\"From text\"}]}]}}";
        EsSearchServiceImpl service = service(transport, true);
        assertEquals(List.of("From source", "From text"), service.suggest("ca", 7));
        transport.searchBody = "not-json";
        assertTrue(service.suggest("ca", null).isEmpty());
    }

    @Test
    void secondhandIndexAndSearchMapFields() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        transport.secondhandHeadCode = 404;
        transport.secondhandSearchBody = "{\"hits\":{\"hits\":[{\"_source\":{\"id\":\"i1\",\"title\":\"Book\",\"content\":\"clean\",\"price\":12.5,\"orderKind\":\"book\",\"schoolId\":7,\"orderState\":0}}]}}";
        EsSearchServiceImpl service = service(transport, true);
        Secondhand item = new Secondhand().setId("i1").setOrderTitle("Book")
                .setOrderContent("clean").setOrderCost(new BigDecimal("12.50"))
                .setOrderKind("book").setSchoolId(7).setOrderState(0).setPublisherId("u1");

        service.indexSecondhand(item);
        List<Secondhand> results = service.searchSecondhand("book", 7, 0, 20);
        assertEquals(1, results.size());
        assertEquals(new BigDecimal("12.5"), results.get(0).getOrderCost());
        assertTrue(transport.requests.stream().anyMatch(r -> r.url().encodedPath().equals("/feige_secondhand")));
        assertDoesNotThrow(() -> service.indexSecondhand(item));
    }

    @Test
    void secondhandIndexUsesDefaultsAndRemainsBestEffortOnFailure() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        transport.secondhandHeadCode = 200;
        transport.defaultCode = 503;
        EsSearchServiceImpl service = service(transport, true);
        Secondhand item = new Secondhand().setId("i1").setOrderTitle("Book");

        service.indexSecondhand(item);

        Request request = transport.requests.stream()
                .filter(candidate -> candidate.url().encodedPath().equals("/feige_secondhand/_doc/i1"))
                .findFirst().orElseThrow();
        JsonNode document = new ObjectMapper().readTree(transport.requestBody(request));
        assertEquals(0, document.get("price").asInt());
        assertTrue(document.get("createTime").isNull());
    }

    @Test
    void secondhandSearchAcceptsDocumentsWithOnlyTheirRequiredIdentity() {
        RecordingTransport transport = new RecordingTransport();
        transport.secondhandSearchBody = "{\"hits\":{\"hits\":[{\"_source\":{\"id\":\"i1\"}}]}}";
        EsSearchServiceImpl service = service(transport, true);

        List<Secondhand> results = service.searchSecondhand("book", 0, 0, 20);

        assertEquals(1, results.size());
        assertEquals("i1", results.getFirst().getId());
        assertNull(results.getFirst().getOrderTitle());
        assertNull(results.getFirst().getOrderContent());
        assertNull(results.getFirst().getOrderKind());
    }

    @Test
    void secondhandSearchHandlesNonSuccessfulAndMalformedResponses() {
        RecordingTransport transport = new RecordingTransport();
        EsSearchServiceImpl service = service(transport, true);
        transport.secondhandSearchCode = 500;
        assertTrue(service.searchSecondhand("x", 0, 0, 10).isEmpty());
        transport.secondhandSearchCode = 200;
        transport.secondhandSearchBody = "{\"hits\":{\"hits\":[{\"_source\":{\"price\":\"bad\"}}]}}";
        assertTrue(service.searchSecondhand("x", 0, 0, 10).isEmpty());
    }

    private static EsSearchServiceImpl service(RecordingTransport transport, boolean enabled) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(transport).build();
        EsSearchServiceImpl service = new EsSearchServiceImpl(new ObjectMapper(), client);
        ReflectionTestUtils.setField(service, "scheme", "http");
        ReflectionTestUtils.setField(service, "host", "es.test");
        ReflectionTestUtils.setField(service, "port", 9200);
        ReflectionTestUtils.setField(service, "username", "user");
        ReflectionTestUtils.setField(service, "password", "pass");
        ReflectionTestUtils.setField(service, "enabled", enabled);
        return service;
    }

    private static final class RecordingTransport implements Interceptor {
        final List<Request> requests = new ArrayList<>();
        int healthCode = 200, contentHeadCode = 200, secondhandHeadCode = 200;
        int searchCode = 200, secondhandSearchCode = 200, defaultCode = 200;
        String searchBody = "{\"hits\":{\"hits\":[]}}";
        String secondhandSearchBody = "{\"hits\":{\"hits\":[]}}";
        String failPath;

        @Override
        public Response intercept(Chain chain) throws java.io.IOException {
            Request request = chain.request();
            requests.add(request);
            String path = request.url().encodedPath();
            if (path.equals(failPath)) {
                throw new java.io.IOException("simulated Elasticsearch transport failure");
            }
            int code = defaultCode;
            String body = "{}";
            if (path.endsWith("/_cluster/health")) code = healthCode;
            else if (request.method().equals("HEAD") && path.endsWith("/feige_content")) code = contentHeadCode;
            else if (request.method().equals("HEAD") && path.endsWith("/feige_secondhand")) code = secondhandHeadCode;
            else if (path.endsWith("/feige_content/_search")) { code = searchCode; body = searchBody; }
            else if (path.endsWith("/feige_secondhand/_search")) { code = secondhandSearchCode; body = secondhandSearchBody; }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(code).message(code >= 400 ? "error" : "OK")
                    .body(ResponseBody.create(body, JSON)).build();
        }

        Request last() { return requests.get(requests.size() - 1); }
        String requestBody(int index) throws java.io.IOException { return requestBody(requests.get(index)); }
        String requestBody(Request request) throws java.io.IOException { return request.body() == null ? "" : bodyToString(request.body()); }
        private String bodyToString(RequestBody body) throws java.io.IOException {
            okio.Buffer buffer = new okio.Buffer();
            body.writeTo(buffer);
            return buffer.readUtf8();
        }
    }
}
