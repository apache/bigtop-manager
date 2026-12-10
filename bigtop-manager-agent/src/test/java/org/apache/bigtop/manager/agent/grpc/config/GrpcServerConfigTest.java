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
package org.apache.bigtop.manager.agent.grpc.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindingPostProcessor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import io.grpc.ServerBuilder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

public class GrpcServerConfigTest {

    @Test
    public void testAgentAuthSettingsBindFromProvisionedEnvironment() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            var sources = context.getEnvironment().getPropertySources();
            String environment = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            sources.replace(
                    environment,
                    new SystemEnvironmentPropertySource(
                            environment,
                            Map.of(
                                    "GRPC_CERTS_DIR", "conf/test-certs",
                                    "GRPC_AUTH_JWT_ISSUER", "test-server",
                                    "GRPC_AUTH_JWT_AUDIENCE", "test-agent")));
            new YamlPropertySourceLoader()
                    .load("application", new ClassPathResource("application.yml"))
                    .forEach(sources::addLast);
            ConfigurationPropertiesBindingPostProcessor.register(context);
            context.register(GrpcAuthProperties.class);
            context.refresh();

            GrpcAuthProperties props = context.getBean(GrpcAuthProperties.class);
            assertEquals("conf/test-certs", props.getCertsDir());
            assertEquals("test-server", props.getJwt().getIssuer());
            assertEquals("test-agent", props.getJwt().getAudience());
        }
    }

    @Test
    public void testUnsupportedModeIsRejected() {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt-notls");

        assertThrows(
                IllegalArgumentException.class, () -> GrpcServerConfig.configureTls(mock(ServerBuilder.class), props));
    }

    @Test
    public void testJwtModeRequiresServerCertificateAndKey() {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt");

        assertThrows(
                IllegalStateException.class, () -> GrpcServerConfig.configureTls(mock(ServerBuilder.class), props));
    }

    @Test
    public void testMtlsModeRequiresAllCertificatePaths() {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("mtls");
        props.getTls().setCertChainPath("/tmp/agent.crt");
        props.getTls().setPrivateKeyPath("/tmp/agent.key");

        assertThrows(
                IllegalStateException.class, () -> GrpcServerConfig.configureTls(mock(ServerBuilder.class), props));
    }
}
