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

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.util.regex.Pattern;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PosixUtils {

    private static final Pattern SAFE_ABSOLUTE_PATH_PATTERN =
            Pattern.compile("^/[a-zA-Z0-9._-]+(?:/[a-zA-Z0-9._-]+)*/?$");

    private static final Pattern RELATIVE_SEGMENT_PATTERN = Pattern.compile("(?:^|/)\\.{1,2}(?:/|$)");

    private static final Pattern SAFE_ACCOUNT_NAME_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_.-]{0,31}\\$?$");

    /**
     * Validate that a POSIX path is a safe non-root absolute path without {@code .} / {@code ..}
     * segments or shell metacharacters.
     *
     * @param path POSIX absolute path
     * @return true if valid, false otherwise
     */
    public static boolean isSafeAbsolutePath(String path) {
        return path != null
                && SAFE_ABSOLUTE_PATH_PATTERN.matcher(path).matches()
                && !RELATIVE_SEGMENT_PATTERN.matcher(path).find();
    }

    /**
     * Validate that a POSIX user or group name matches standard safe naming rules.
     *
     * @param name POSIX user or group name
     * @return true if valid, false otherwise
     */
    public static boolean isValidAccountName(String name) {
        return name != null && SAFE_ACCOUNT_NAME_PATTERN.matcher(name).matches();
    }
}
