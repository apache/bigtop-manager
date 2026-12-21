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
package org.apache.bigtop.manager.server.tools.functions;

import org.apache.bigtop.manager.common.utils.JsonUtils;
import org.apache.bigtop.manager.dao.po.HostPO;
import org.apache.bigtop.manager.dao.query.HostQuery;
import org.apache.bigtop.manager.server.model.converter.HostConverter;
import org.apache.bigtop.manager.server.model.vo.HostVO;
import org.apache.bigtop.manager.server.model.vo.PageVO;
import org.apache.bigtop.manager.server.service.HostService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.pagehelper.PageInfo;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.service.tool.ToolExecutor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostFunctionsTest {

    @Mock
    private HostService hostService;

    @InjectMocks
    private HostFunctions hostFunctions;

    private HostVO testHost;
    private PageVO<HostVO> testPage;

    @BeforeEach
    void setUp() {
        HostPO host = new HostPO();
        host.setId(1L);
        host.setHostname("test-host");
        host.setSshPassword("test-password");
        host.setSshKeyString("test-key");
        host.setSshKeyFilename("test-key-file");
        host.setSshKeyPassword("test-passphrase");
        testHost = HostConverter.INSTANCE.fromPO2VO(host);
        testPage = PageVO.of(new PageInfo<>(List.of(host)));
    }

    @Test
    void testGetHostByIdToolSpecification() {
        Map<ToolSpecification, ToolExecutor> tools = hostFunctions.getHostById();
        assertEquals(1, tools.size());

        ToolSpecification spec = tools.keySet().iterator().next();
        Map<String, JsonSchemaElement> params = spec.parameters().properties();

        assertEquals(1, params.size());
        assertTrue(params.containsKey("hostId"));
    }

    @Test
    void testGetHostByIdExecutorFound() {
        when(hostService.get(1L)).thenReturn(testHost);

        Map<ToolSpecification, ToolExecutor> tools = hostFunctions.getHostById();
        ToolExecutor executor = tools.values().iterator().next();

        String arguments = "{\"hostId\": 1}";
        String result = executor.execute(
                ToolExecutionRequest.builder().arguments(arguments).build(), null);

        assertHostWithoutCredentials(JsonUtils.readFromString(result, JsonNode.class));
    }

    @Test
    void testGetHostByIdExecutorNotFound() {
        when(hostService.get(anyLong())).thenReturn(null);

        Map<ToolSpecification, ToolExecutor> tools = hostFunctions.getHostById();
        ToolExecutor executor = tools.values().iterator().next();

        String arguments = "{\"hostId\": 999}";
        String result = executor.execute(
                ToolExecutionRequest.builder().arguments(arguments).build(), null);

        assertEquals("Host not found", result);
    }

    @Test
    void testGetHostByNameToolSpecification() {
        Map<ToolSpecification, ToolExecutor> tools = hostFunctions.getHostByName();
        assertEquals(1, tools.size());

        ToolSpecification spec = tools.keySet().iterator().next();
        assertEquals("getHostByName", spec.name());
        assertEquals("Get host information based on cluster name", spec.description());
        Map<String, JsonSchemaElement> params = spec.parameters().properties();
        assertEquals(1, params.size());
        assertTrue(params.containsKey("hostName"));
    }

    @Test
    void testGetHostByNameExecutor() {
        HostQuery query = new HostQuery();
        query.setHostname("test-host");
        when(hostService.list(query)).thenReturn(testPage);

        Map<ToolSpecification, ToolExecutor> tools = hostFunctions.getHostByName();
        ToolExecutor executor = tools.values().iterator().next();

        String arguments = "{\"hostName\":\"test-host\"}";
        String result = executor.execute(
                ToolExecutionRequest.builder().arguments(arguments).build(), null);

        JsonNode page = JsonUtils.readFromString(result, JsonNode.class);
        assertEquals(1, page.path("total").asInt());
        assertHostWithoutCredentials(page.path("content").path(0));
    }

    private void assertHostWithoutCredentials(JsonNode host) {
        assertEquals("test-host", host.path("hostname").asText());
        assertFalse(host.has("sshPassword"));
        assertFalse(host.has("sshKeyString"));
        assertFalse(host.has("sshKeyFilename"));
        assertFalse(host.has("sshKeyPassword"));
    }

    @Test
    void testGetAllFunctions() {
        Map<ToolSpecification, ToolExecutor> functions = hostFunctions.getAllFunctions();
        assertEquals(2, functions.size());
        assertTrue(functions.keySet().stream().anyMatch(s -> s.name().equals("getHostById")));
        assertTrue(functions.keySet().stream().anyMatch(s -> s.name().equals("getHostByName")));
    }
}
