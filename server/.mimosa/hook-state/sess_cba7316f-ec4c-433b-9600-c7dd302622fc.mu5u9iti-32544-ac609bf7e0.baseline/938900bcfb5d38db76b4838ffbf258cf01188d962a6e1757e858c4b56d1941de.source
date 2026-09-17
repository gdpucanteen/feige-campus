package com.feige.service;

import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.operation.service.PopupNoRemindService;
import com.feige.service.domain.social.service.impl.WeChatWorkServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WeChatWorkServiceImplTest {
    @Mock private BbsConfigService bbsConfigService;
    @Mock private PopupNoRemindService popupNoRemindService;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private RestClient restClient;

    private WeChatWorkServiceImpl service;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(values);
        service = new WeChatWorkServiceImpl(bbsConfigService, popupNoRemindService, redis);
        ReflectionTestUtils.setField(service, "restClient", restClient);
    }

    @Test
    void accessTokenUsesCacheOrParsesRemoteResponse() {
        when(values.get("feige:wecom:access_token:corp")).thenReturn("cached");
        assertEquals("cached", service.getAccessToken("corp", "secret"));
        verify(restClient, never()).get();

        when(values.get("feige:wecom:access_token:corp")).thenReturn(null);
        RestClient.RequestHeadersUriSpec getSpec = mockGetSpec();
        RestClient.ResponseSpec responseSpec = mockResponse(getSpec);
        doReturn(Map.of("errcode", 0, "access_token", "remote", "expires_in", 3600))
                .when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertEquals("remote", service.getAccessToken("corp", "secret"));
        verify(values).set(anyString(), org.mockito.ArgumentMatchers.eq("remote"), any());

        doReturn(Map.of("errcode", 1)).when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertEquals(null, service.getAccessToken("corp", "secret"));
        doThrow(new RuntimeException("network")).when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertEquals(null, service.getAccessToken("corp", "secret"));
    }

    @Test
    void groupMembersAreParsedAndMalformedResponsesAreSafe() {
        RestClient.RequestBodyUriSpec postSpec = org.mockito.Mockito.mock(RestClient.RequestBodyUriSpec.class);
        RestClient.RequestBodySpec bodySpec = org.mockito.Mockito.mock(RestClient.RequestBodySpec.class);
        RestClient.ResponseSpec responseSpec = org.mockito.Mockito.mock(RestClient.ResponseSpec.class);
        doReturn(postSpec).when(restClient).post();
        doReturn(bodySpec).when(postSpec).uri(anyString(), any(Object[].class));
        doReturn(bodySpec).when(bodySpec).body((Object) any());
        doReturn(responseSpec).when(bodySpec).retrieve();
        Map<String, Object> groupChat = Map.of("member_list", List.of(
                Map.of("userid", "u1"), Map.of("userid", " "), Map.of("name", "missing"), "bad"));
        doReturn(Map.of("errcode", 0, "group_chat", groupChat))
                .when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertEquals(List.of("u1"), service.getGroupMemberIds("token", "group"));

        doReturn(Map.of("errcode", 1)).when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertTrue(service.getGroupMemberIds("token", "group").isEmpty());
        doThrow(new RuntimeException("network")).when(responseSpec).body(any(ParameterizedTypeReference.class));
        assertTrue(service.getGroupMemberIds("token", "group").isEmpty());
    }

    @Test
    void groupMembershipHandlesConfigurationAndTokenBranches() {
        assertTrue(service.isUserInGroup("u1", "invalid"));
        when(bbsConfigService.getConfigAsMap("wecom_group_config", 1L)).thenReturn(Map.of());
        assertTrue(service.isUserInGroup("u1", "1"));

        when(bbsConfigService.getConfigAsMap("wecom_group_config", 1L))
                .thenReturn(Map.of("corpId", "", "corpSecret", "secret", "groupId", "group"));
        assertTrue(service.isUserInGroup("u1", "1"));

        when(bbsConfigService.getConfigAsMap("wecom_group_config", 1L))
                .thenReturn(Map.of("corpId", "corp", "corpSecret", "secret", "groupId", "group"));
        when(values.get("feige:wecom:access_token:corp")).thenReturn(null);
        assertTrue(service.isUserInGroup("u1", "1"));

        WeChatWorkServiceImpl spy = org.mockito.Mockito.spy(service);
        doReturn("token").when(spy).getAccessToken("corp", "secret");
        doReturn(List.of("u1", "u2")).when(spy).getGroupMemberIds("token", "group");
        assertTrue(spy.isUserInGroup("u1", "1"));
        assertFalse(spy.isUserInGroup("u3", "1"));
    }

    @Test
    void popupAndNoRemindFlowReturnsExpectedPayload() {
        assertFalse((Boolean) service.checkPopup("", "1").get("showPopup"));
        assertFalse((Boolean) service.checkPopup("u1", "bad").get("showPopup"));

        when(popupNoRemindService.hasNoRemind("u1", "group_join", 1L)).thenReturn(true);
        assertFalse((Boolean) service.checkPopup("u1", "1").get("showPopup"));

        when(popupNoRemindService.hasNoRemind("u1", "group_join", 1L)).thenReturn(false);
        WeChatWorkServiceImpl spy = org.mockito.Mockito.spy(service);
        doReturn(true).when(spy).isUserInGroup("u1", "1");
        assertFalse((Boolean) spy.checkPopup("u1", "1").get("showPopup"));

        doReturn(false).when(spy).isUserInGroup("u1", "1");
        when(bbsConfigService.getConfigAsMap("wecom_group_config", 1L))
                .thenReturn(Map.of("groupName", "Campus", "groupQrCode", "qr", "description", "Join"));
        Map<String, Object> result = spy.checkPopup("u1", "1");
        assertTrue((Boolean) result.get("showPopup"));
        assertEquals("Campus", result.get("groupName"));
        assertEquals("qr", result.get("groupQrCode"));
        assertEquals("Join", result.get("description"));

        spy.setNoRemind("u1", "group_join", 1L);
        verify(popupNoRemindService).setNoRemind("u1", "group_join", 1L);
    }

    private RestClient.RequestHeadersUriSpec mockGetSpec() {
        RestClient.RequestHeadersUriSpec spec = org.mockito.Mockito.mock(RestClient.RequestHeadersUriSpec.class);
        doReturn(spec).when(restClient).get();
        return spec;
    }

    private RestClient.ResponseSpec mockResponse(RestClient.RequestHeadersUriSpec spec) {
        RestClient.RequestHeadersSpec headers = org.mockito.Mockito.mock(RestClient.RequestHeadersSpec.class);
        RestClient.ResponseSpec response = org.mockito.Mockito.mock(RestClient.ResponseSpec.class);
        doReturn(headers).when(spec).uri(anyString(), any(Object[].class));
        doReturn(response).when(headers).retrieve();
        return response;
    }
}
