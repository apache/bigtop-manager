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
package org.apache.bigtop.manager.server.exception;

import org.apache.bigtop.manager.server.enums.LocaleKeys;
import org.apache.bigtop.manager.server.enums.ResponseStatus;
import org.apache.bigtop.manager.server.utils.MessageSourceUtils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class GlobalExceptionHandlerTest {

    @RestController
    static class TestController {

        @GetMapping("/test/not-found")
        void throwNoResourceFound() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.GET, "cluster-manage/clusters/create-cluster");
        }

        @GetMapping("/test/server-error")
        void throwServerException() {
            throw new ServerException("boom");
        }
    }

    @Test
    void exceptionHandler_SendsNotFoundErrorForNoResourceFoundException() throws IOException {
        HttpServletResponse response = mock(HttpServletResponse.class);
        NoResourceFoundException exception =
                new NoResourceFoundException(HttpMethod.GET, "cluster-manage/clusters/create-cluster");

        new GlobalExceptionHandler().exceptionHandler(exception, response);

        verify(response).sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    @Test
    void mockMvc_NoResourceFoundExceptionReturns404WithoutErrorBody() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        MvcResult result = mockMvc.perform(get("/test/not-found"))
                .andExpect(status().isNotFound())
                .andReturn();

        assertEquals("", result.getResponse().getContentAsString());
    }

    @Test
    void mockMvc_ServerExceptionReturnsInternalServerErrorJson() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        try (MockedStatic<MessageSourceUtils> messageSourceUtils = mockStatic(MessageSourceUtils.class)) {
            messageSourceUtils
                    .when(() -> MessageSourceUtils.getMessage(LocaleKeys.REQUEST_FAILED))
                    .thenReturn("Internal Server Error");

            MvcResult result = mockMvc.perform(get("/test/server-error"))
                    .andExpect(status().isOk())
                    .andReturn();

            String body = result.getResponse().getContentAsString();
            assertTrue(body.contains("\"code\":" + ResponseStatus.INTERNAL_SERVER_ERROR.getCode()));
            assertTrue(body.contains("\"failed\":true"));
        }
    }
}
