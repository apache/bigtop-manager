/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.bigtop.manager.server.controller;

import org.apache.bigtop.manager.dao.query.HostQuery;
import org.apache.bigtop.manager.server.enums.ResponseStatus;
import org.apache.bigtop.manager.server.exception.GlobalExceptionHandler;
import org.apache.bigtop.manager.server.model.dto.HostDTO;
import org.apache.bigtop.manager.server.model.req.HostReq;
import org.apache.bigtop.manager.server.model.vo.HostVO;
import org.apache.bigtop.manager.server.model.vo.PageVO;
import org.apache.bigtop.manager.server.service.HostService;
import org.apache.bigtop.manager.server.utils.MessageSourceUtils;
import org.apache.bigtop.manager.server.utils.ResponseEntity;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@ExtendWith(MockitoExtension.class)
class HostControllerTest {

    private static final LocalValidatorFactoryBean VALIDATOR = new LocalValidatorFactoryBean();

    @Mock
    private HostService hostService;

    @InjectMocks
    private HostController hostController;

    private MockedStatic<MessageSourceUtils> mockedMessageSourceUtils;

    @BeforeAll
    static void initializeValidator() {
        VALIDATOR.afterPropertiesSet();
    }

    @AfterAll
    static void closeValidator() {
        VALIDATOR.close();
    }

    @BeforeEach
    void setUp() {
        mockedMessageSourceUtils = Mockito.mockStatic(MessageSourceUtils.class);
        when(MessageSourceUtils.getMessage(any())).thenReturn("Mocked message");
    }

    @AfterEach
    void tearDown() {
        mockedMessageSourceUtils.close();
    }

    @Test
    void listReturnsAllHosts() {
        PageVO<HostVO> hosts = new PageVO<>();
        HostQuery hostQuery = new HostQuery();
        when(hostService.list(hostQuery)).thenReturn(hosts);

        ResponseEntity<PageVO<HostVO>> response = hostController.list(hostQuery);

        assertTrue(response.isSuccess());
        assertEquals(hosts, response.getData());
    }

    @Test
    void getReturnsHost() {
        Long hostId = 1L;
        HostVO host = new HostVO();
        when(hostService.get(hostId)).thenReturn(host);

        ResponseEntity<HostVO> response = hostController.get(hostId);

        assertTrue(response.isSuccess());
        assertEquals(host, response.getData());
    }

    @Test
    void updateReturnsUpdatedHost() {
        Long hostId = 1L;
        HostReq hostReq = new HostReq();
        HostVO updatedHost = new HostVO();
        when(hostService.update(anyLong(), any(HostDTO.class))).thenReturn(updatedHost);

        ResponseEntity<HostVO> response = hostController.update(hostId, hostReq);

        assertTrue(response.isSuccess());
        assertEquals(updatedHost, response.getData());
    }

    @Test
    void deleteReturnsSuccess() {
        Long hostId = 1L;
        when(hostService.remove(hostId)).thenReturn(true);

        ResponseEntity<Boolean> response = hostController.remove(hostId);

        assertTrue(response.isSuccess());
        assertTrue(response.getData());
    }

    @Test
    void checkConnectionReturnsSuccess() {
        HostReq hostReq = new HostReq();
        when(hostService.checkConnection(any(HostDTO.class))).thenReturn(true);

        ResponseEntity<Boolean> response = hostController.checkConnection(hostReq);

        assertTrue(response.isSuccess());
        assertTrue(response.getData());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/hosts", "/hosts/install-dependencies"})
    void hostProvisioningRejectsEmptyRequestsAndInvalidHostnames(String endpoint) throws Exception {
        MockMvc mvc = mockMvc();
        boolean batch = endpoint.endsWith("/install-dependencies");

        for (String payload : List.of(
                "{}",
                "{\"hostnames\":null}",
                "{\"hostnames\":[]}",
                "{\"hostnames\":[null]}",
                "{\"hostnames\":[\"\"]}",
                "{\"hostnames\":[\" \"]}")) {
            assertResponseCode(
                    mvc, post(endpoint), batch ? "[" + payload + "]" : payload, ResponseStatus.PARAMETER_ERROR);
        }
        if (batch) {
            assertResponseCode(mvc, post(endpoint), "[]", ResponseStatus.PARAMETER_ERROR);
            assertResponseCode(mvc, post(endpoint), "[null]", ResponseStatus.PARAMETER_ERROR);
            assertResponseCode(mvc, post(endpoint), "[{\"hostnames\":[\"host1\"]},{}]", ResponseStatus.PARAMETER_ERROR);
        }
        verifyNoInteractions(hostService);

        for (String payload : List.of("{\"hostnames\":[\"host1\"]}")) {
            assertResponseCode(mvc, post(endpoint), batch ? "[" + payload + "]" : payload, ResponseStatus.SUCCESS);
        }
    }

    @Test
    void partialUpdateDoesNotRequireHostnames() throws Exception {
        MockMvc mvc = mockMvc();
        assertResponseCode(mvc, put("/hosts/1"), "{\"desc\":\"updated\"}", ResponseStatus.SUCCESS);
    }

    private MockMvc mockMvc() {
        MethodValidationPostProcessor processor = new MethodValidationPostProcessor();
        processor.setValidator(VALIDATOR);
        processor.setProxyTargetClass(true);
        processor.afterPropertiesSet();
        Object controller = processor.postProcessAfterInitialization(hostController, "hostController");
        return MockMvcBuilders.standaloneSetup(controller)
                .setValidator(VALIDATOR)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private void assertResponseCode(
            MockMvc mvc, MockHttpServletRequestBuilder request, String payload, ResponseStatus expected)
            throws Exception {
        MvcResult result = mvc.perform(
                        request.contentType(MediaType.APPLICATION_JSON).content(payload))
                .andReturn();
        assertEquals(
                expected.getCode().intValue(),
                new ObjectMapper()
                        .readTree(result.getResponse().getContentAsString())
                        .get("code")
                        .asInt());
    }

    @Test
    void listReturnsEmptyForInvalidClusterId() {
        HostQuery hostQuery = new HostQuery();
        when(hostService.list(hostQuery)).thenReturn(new PageVO<>());

        ResponseEntity<PageVO<HostVO>> response = hostController.list(hostQuery);

        assertTrue(response.isSuccess());
        assertNull(response.getData().getContent());
    }

    @Test
    void getReturnsNullForInvalidHostId() {
        Long hostId = 999L;
        when(hostService.get(hostId)).thenReturn(null);

        ResponseEntity<HostVO> response = hostController.get(hostId);

        assertTrue(response.isSuccess());
        assertNull(response.getData());
    }

    @Test
    void updateReturnsNullForInvalidHostId() {
        Long hostId = 999L;
        HostReq hostReq = new HostReq();
        when(hostService.update(anyLong(), any(HostDTO.class))).thenReturn(null);

        ResponseEntity<HostVO> response = hostController.update(hostId, hostReq);

        assertTrue(response.isSuccess());
        assertNull(response.getData());
    }

    @Test
    void deleteReturnsFalseForInvalidHostId() {
        Long hostId = 999L;
        when(hostService.remove(hostId)).thenReturn(false);

        ResponseEntity<Boolean> response = hostController.remove(hostId);

        assertTrue(response.isSuccess());
        assertFalse(response.getData());
    }

    @Test
    void checkConnectionReturnsFalseForInvalidHostnames() {
        HostReq hostReq = new HostReq();
        when(hostService.checkConnection(any(HostDTO.class))).thenReturn(false);

        ResponseEntity<Boolean> response = hostController.checkConnection(hostReq);

        assertTrue(response.isSuccess());
        assertFalse(response.getData());
    }
}
