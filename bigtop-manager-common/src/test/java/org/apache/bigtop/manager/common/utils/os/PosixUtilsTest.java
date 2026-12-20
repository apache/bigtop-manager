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
package org.apache.bigtop.manager.common.utils.os;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PosixUtilsTest {

    @Test
    void isSafeAbsolutePathValid() {
        assertTrue(PosixUtils.isSafeAbsolutePath("/opt"));
        assertTrue(PosixUtils.isSafeAbsolutePath("/opt/"));
        assertTrue(PosixUtils.isSafeAbsolutePath("/opt/bigtop-3.3.0/services"));
        assertTrue(PosixUtils.isSafeAbsolutePath("/opt/app..v1"));
    }

    @Test
    void isSafeAbsolutePathInvalid() {
        assertFalse(PosixUtils.isSafeAbsolutePath(null));
        assertFalse(PosixUtils.isSafeAbsolutePath(""));
        assertFalse(PosixUtils.isSafeAbsolutePath(" "));
        assertFalse(PosixUtils.isSafeAbsolutePath("/"));
        assertFalse(PosixUtils.isSafeAbsolutePath("///"));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt//services"));
        assertFalse(PosixUtils.isSafeAbsolutePath("opt/services"));
        assertFalse(PosixUtils.isSafeAbsolutePath("/."));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt/."));
        assertFalse(PosixUtils.isSafeAbsolutePath("/.."));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt/.."));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt/../etc"));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt; id"));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt/$(whoami)"));
        assertFalse(PosixUtils.isSafeAbsolutePath("/opt/with space"));
    }

    @Test
    void isValidAccountNameValid() {
        assertTrue(PosixUtils.isValidAccountName("root"));
        assertTrue(PosixUtils.isValidAccountName("bigtop"));
        assertTrue(PosixUtils.isValidAccountName("_svc-user.1"));
        assertTrue(PosixUtils.isValidAccountName("machine$"));
    }

    @Test
    void isValidAccountNameInvalid() {
        assertFalse(PosixUtils.isValidAccountName(null));
        assertFalse(PosixUtils.isValidAccountName(""));
        assertFalse(PosixUtils.isValidAccountName("1user"));
        assertFalse(PosixUtils.isValidAccountName("-user"));
        assertFalse(PosixUtils.isValidAccountName("hdfs;id"));
        assertFalse(PosixUtils.isValidAccountName("user name"));
        assertFalse(PosixUtils.isValidAccountName("a".repeat(33)));
    }
}
