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
package org.apache.bigtop.manager.grpc.auth;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal strict JSON helper for flat JWT header and claim objects without external JSON dependencies.
 */
final class GrpcJwtJson {

    private GrpcJwtJson() {}

    static String toJson(Map<String, Object> fields) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            appendString(sb, entry.getKey());
            sb.append(':');
            Object val = entry.getValue();
            if (val instanceof Number) {
                sb.append(val);
            } else {
                appendString(sb, val.toString());
            }
        }
        sb.append('}');
        return sb.toString();
    }

    static Map<String, Object> parseFlatObject(String json) {
        if (json == null) {
            throw new GrpcAuthException("JWT JSON segment is null");
        }
        Parser parser = new Parser(json);
        return parser.parseObject();
    }

    private static void appendString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String input;
        private int pos;

        private Parser(String input) {
            this.input = input;
        }

        Map<String, Object> parseObject() {
            skipWhitespace();
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                pos++;
                skipWhitespace();
                ensureEof();
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = parseString();
                if (map.containsKey(key)) {
                    throw new GrpcAuthException("Duplicate JSON key in JWT: " + key);
                }
                skipWhitespace();
                expect(':');
                skipWhitespace();
                Object value = parseValue();
                map.put(key, value);
                skipWhitespace();
                char next = peek();
                if (next == ',') {
                    pos++;
                } else if (next == '}') {
                    pos++;
                    break;
                } else {
                    throw new GrpcAuthException("Malformed JSON in JWT");
                }
            }
            skipWhitespace();
            ensureEof();
            return map;
        }

        private Object parseValue() {
            char c = peek();
            if (c == '"') {
                return parseString();
            }
            if (c == '-' || (c >= '0' && c <= '9')) {
                return parseLong();
            }
            throw new GrpcAuthException("Unsupported JSON value type in JWT");
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= input.length()) {
                        throw new GrpcAuthException("Unterminated escape in JWT JSON");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) {
                                throw new GrpcAuthException("Invalid unicode escape in JWT JSON");
                            }
                            String hex = input.substring(pos, pos + 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException e) {
                                throw new GrpcAuthException("Invalid unicode escape in JWT JSON", e);
                            }
                        }
                        default -> throw new GrpcAuthException("Invalid escape character in JWT JSON");
                    }
                } else if (c < 0x20) {
                    throw new GrpcAuthException("Unescaped control character in JWT JSON");
                } else {
                    sb.append(c);
                }
            }
            throw new GrpcAuthException("Unterminated string in JWT JSON");
        }

        private Long parseLong() {
            int start = pos;
            if (input.charAt(pos) == '-') {
                pos++;
            }
            int digitsStart = pos;
            while (pos < input.length() && input.charAt(pos) >= '0' && input.charAt(pos) <= '9') {
                pos++;
            }
            if (pos == digitsStart) {
                throw new GrpcAuthException("Invalid numeric claim in JWT JSON");
            }
            try {
                return Long.parseLong(input.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new GrpcAuthException("Numeric claim overflow in JWT JSON", e);
            }
        }

        private void skipWhitespace() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private char peek() {
            if (pos >= input.length()) {
                throw new GrpcAuthException("Unexpected end of JWT JSON");
            }
            return input.charAt(pos);
        }

        private void expect(char expected) {
            if (peek() != expected) {
                throw new GrpcAuthException("Malformed JSON in JWT");
            }
            pos++;
        }

        private void ensureEof() {
            if (pos != input.length()) {
                throw new GrpcAuthException("Trailing characters in JWT JSON");
            }
        }
    }
}
