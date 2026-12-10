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
package org.apache.bigtop.manager.stack.core.executor;

import org.apache.bigtop.manager.common.shell.ShellResult;
import org.apache.bigtop.manager.grpc.payload.ComponentCommandPayload;
import org.apache.bigtop.manager.stack.core.annotations.CustomCommand;
import org.apache.bigtop.manager.stack.core.exception.StackException;
import org.apache.bigtop.manager.stack.core.spi.param.Params;
import org.apache.bigtop.manager.stack.core.spi.script.AbstractScript;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class StackExecutorTest {

    private final DummyScript script = new DummyScript();

    @Test
    public void testStandardCommandAllowed() throws Exception {
        ComponentCommandPayload payload = new ComponentCommandPayload();
        payload.setCommand("start");

        Method method = StackExecutor.resolveCommandMethod(script, payload);
        assertEquals("start", method.getName());
    }

    @Test
    public void testAnnotatedCustomCommandAllowed() throws Exception {
        ComponentCommandPayload payload = new ComponentCommandPayload();
        payload.setCommand("custom");
        payload.setCustomCommand("allowed_custom");

        Method method = StackExecutor.resolveCommandMethod(script, payload);
        assertEquals("allowedCustom", method.getName());
    }

    @Test
    public void testUnannotatedCustomCommandRejected() {
        ComponentCommandPayload payload = new ComponentCommandPayload();
        payload.setCommand("custom");
        payload.setCustomCommand("unannotated_helper");

        assertThrows(StackException.class, () -> StackExecutor.resolveCommandMethod(script, payload));
    }

    @Test
    public void testNonStandardDirectCommandRejected() {
        ComponentCommandPayload payload = new ComponentCommandPayload();
        payload.setCommand("allowed_custom");

        assertThrows(StackException.class, () -> StackExecutor.resolveCommandMethod(script, payload));
    }

    public static class DummyScript extends AbstractScript {

        @Override
        public ShellResult start(Params params) {
            return ShellResult.success();
        }

        @Override
        public ShellResult stop(Params params) {
            return ShellResult.success();
        }

        @Override
        public ShellResult status(Params params) {
            return ShellResult.success();
        }

        @CustomCommand
        public ShellResult allowedCustom(Params params) {
            return ShellResult.success();
        }

        public ShellResult unannotatedHelper(Params params) {
            return ShellResult.success();
        }

        @Override
        public String getComponentName() {
            return "dummy";
        }
    }
}
