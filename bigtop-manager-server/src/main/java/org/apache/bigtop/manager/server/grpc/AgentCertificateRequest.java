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
package org.apache.bigtop.manager.server.grpc;

import org.apache.bigtop.manager.grpc.auth.GrpcAuthException;

import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder;
import org.bouncycastle.pkcs.PKCS10CertificationRequest;
import org.bouncycastle.pkcs.PKCSException;

import java.io.IOException;
import java.io.StringReader;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;

public final class AgentCertificateRequest {

    private AgentCertificateRequest() {}

    public static PublicKey verifiedPublicKey(String pem) {
        if (pem == null || pem.length() > 16384) {
            throw new GrpcAuthException("Invalid agent certificate request");
        }
        try (PEMParser parser = new PEMParser(new StringReader(pem))) {
            Object object = parser.readObject();
            if (!(object instanceof PKCS10CertificationRequest request)
                    || parser.readObject() != null
                    || !PKCSObjectIdentifiers.sha256WithRSAEncryption.equals(
                            request.getSignatureAlgorithm().getAlgorithm())) {
                throw new GrpcAuthException("Invalid agent certificate request");
            }
            PublicKey key = new JcaPEMKeyConverter().getPublicKey(request.getSubjectPublicKeyInfo());
            if (!(key instanceof RSAPublicKey rsa)
                    || rsa.getModulus().bitLength() < 2048
                    || rsa.getModulus().bitLength() > 8192
                    || !request.isSignatureValid(new JcaContentVerifierProviderBuilder().build(key))) {
                throw new GrpcAuthException("Invalid agent certificate request signature or key");
            }
            return key;
        } catch (GrpcAuthException e) {
            throw e;
        } catch (IOException | OperatorCreationException | PKCSException | IllegalArgumentException e) {
            throw new GrpcAuthException("Failed to verify agent certificate request", e);
        }
    }
}
