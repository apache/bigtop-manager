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
package org.apache.bigtop.manager.server.interceptor;

import org.apache.bigtop.manager.common.utils.JsonUtils;
import org.apache.bigtop.manager.server.holder.SessionUserHolder;
import org.apache.bigtop.manager.server.utils.ResponseEntity;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthInterceptorTest {

    @AfterEach
    void tearDown() {
        SessionUserHolder.clear();
    }

    @Test
    void preHandle_InterleavedValidRequest_DoesNotClobberRejectedResponse() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor();
        ResponseEntity<?> rejectEntity = new ResponseEntity<>(10000, "unauthenticated");

        TokenAuthenticator stubAuth = new TokenAuthenticator() {
            @Override
            public ResponseEntity<?> authenticate(HttpServletRequest request) {
                return "valid".equals(request.getHeader("Token")) ? null : rejectEntity;
            }
        };
        ReflectionTestUtils.setField(interceptor, "tokenAuthenticator", stubAuth);

        CountDownLatch enteredRejectPath = new CountDownLatch(1);
        CountDownLatch validFinished = new CountDownLatch(1);

        // Pause the invalid request right before it serializes the error body so a concurrent
        // valid request runs preHandle() in between; a shared instance field would be overwritten
        // with null here.
        MockHttpServletResponse invalidResp = new MockHttpServletResponse() {
            @Override
            public void setHeader(String name, String value) {
                super.setHeader(name, value);
                enteredRejectPath.countDown();
                try {
                    assertTrue(validFinished.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> invalidFuture =
                    pool.submit(() -> interceptor.preHandle(new MockHttpServletRequest(), invalidResp, new Object()));

            Future<Boolean> validFuture = pool.submit(() -> {
                assertTrue(enteredRejectPath.await(5, TimeUnit.SECONDS));
                try {
                    MockHttpServletRequest validReq = new MockHttpServletRequest();
                    validReq.addHeader("Token", "valid");
                    HttpServletResponse validResp = new MockHttpServletResponse();
                    return interceptor.preHandle(validReq, validResp, new Object());
                } finally {
                    validFinished.countDown();
                }
            });

            assertFalse(invalidFuture.get(5, TimeUnit.SECONDS));
            assertTrue(validFuture.get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        ResponseEntity<?> body = JsonUtils.readFromString(invalidResp.getContentAsString(), ResponseEntity.class);
        assertEquals(10000, body.getCode());
    }

    @Test
    void preHandle_ConcurrentValidAndInvalidRequests_NeverAdmitsInvalidOrCorruptsResponse() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor();
        ResponseEntity<?> rejectEntity = new ResponseEntity<>(10000, "unauthenticated");

        TokenAuthenticator stubAuth = new TokenAuthenticator() {
            @Override
            public ResponseEntity<?> authenticate(HttpServletRequest request) {
                return "valid".equals(request.getHeader("Token")) ? null : rejectEntity;
            }
        };
        ReflectionTestUtils.setField(interceptor, "tokenAuthenticator", stubAuth);

        int threads = 16;
        int iterationsPerThread = 2_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger invalidAdmitted = new AtomicInteger();
        AtomicInteger invalidCorrupted = new AtomicInteger();
        AtomicInteger validRejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {
                final boolean sendValid = (t % 2 == 0);
                futures.add(pool.submit(() -> {
                    start.await();
                    Object handler = new Object();
                    for (int i = 0; i < iterationsPerThread; i++) {
                        MockHttpServletRequest req = new MockHttpServletRequest();
                        if (sendValid) {
                            req.addHeader("Token", "valid");
                        }
                        MockHttpServletResponse resp = new MockHttpServletResponse();
                        boolean admitted = interceptor.preHandle(req, resp, handler);
                        if (sendValid) {
                            if (!admitted) {
                                validRejected.incrementAndGet();
                            }
                        } else {
                            if (admitted) {
                                invalidAdmitted.incrementAndGet();
                            } else {
                                ResponseEntity<?> body =
                                        JsonUtils.readFromString(resp.getContentAsString(), ResponseEntity.class);
                                if (body == null || !Integer.valueOf(10000).equals(body.getCode())) {
                                    invalidCorrupted.incrementAndGet();
                                }
                            }
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(0, invalidAdmitted.get(), "Unauthenticated requests must never be admitted");
        assertEquals(0, invalidCorrupted.get(), "Rejected responses must never be corrupted by concurrent requests");
        assertEquals(0, validRejected.get(), "Authenticated requests must not be rejected");
    }

    @Test
    void afterCompletion_ClearsSessionUserHolder() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor();
        SessionUserHolder.setUserId(42L);

        interceptor.afterCompletion(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object(), null);

        assertNull(SessionUserHolder.getUserId());
    }

    @Test
    void preHandle_InvalidRequestWritesErrorResponse() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor();
        ResponseEntity<?> rejectEntity = new ResponseEntity<>(10000, "Please log in first");
        TokenAuthenticator stubAuth = new TokenAuthenticator() {
            @Override
            public ResponseEntity<?> authenticate(HttpServletRequest request) {
                return rejectEntity;
            }
        };
        ReflectionTestUtils.setField(interceptor, "tokenAuthenticator", stubAuth);

        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean allowed = interceptor.preHandle(new MockHttpServletRequest(), resp, new Object());

        assertFalse(allowed);
        ResponseEntity<?> body = JsonUtils.readFromString(resp.getContentAsString(), ResponseEntity.class);
        assertEquals(10000, body.getCode());
    }

    @Test
    void preHandle_ValidRequestAllowsHandler() throws Exception {
        AuthInterceptor interceptor = new AuthInterceptor();
        TokenAuthenticator stubAuth = new TokenAuthenticator() {
            @Override
            public ResponseEntity<?> authenticate(HttpServletRequest request) {
                return null;
            }
        };
        ReflectionTestUtils.setField(interceptor, "tokenAuthenticator", stubAuth);

        boolean allowed =
                interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object());

        assertTrue(allowed);
    }
}
