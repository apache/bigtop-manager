<!--
  ~ Licensed to the Apache Software Foundation (ASF) under one
  ~ or more contributor license agreements.  See the NOTICE file
  ~ distributed with this work for additional information
  ~ regarding copyright ownership.  The ASF licenses this file
  ~ to you under the Apache License, Version 2.0 (the
  ~ "License"); you may not use this file except in compliance
  ~ with the License.  You may obtain a copy of the License at
  ~
  ~    https://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing,
  ~ software distributed under the License is distributed on an
  ~ "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
  ~ KIND, either express or implied.  See the License for the
  ~ specific language governing permissions and limitations
  ~ under the License.
-->

# Security Policy & Security Model

## Reporting a Vulnerability

Apache Bigtop Manager follows the [Apache Software Foundation Security Process](https://www.apache.org/security/).

If you discover a security vulnerability in Apache Bigtop Manager, **please do not open a public GitHub issue or discuss it on public mailing lists**. Instead, report it privately to the Apache Security Team at:

- **Email**: [security@apache.org](mailto:security@apache.org)

Please include as much detail as possible (affected version/commit, reproduction steps, impact assessment, and any suggested remediation).

## Security Model & Trust Boundaries

Apache Bigtop Manager consists of a central **Server** (`bigtop-manager-server`) and **Agents** (`bigtop-manager-agent`) deployed on managed cluster hosts.

### 1. External API / Web UI / MCP Surface (Server)

- **Trust boundary**: Unauthenticated network clients vs. authenticated Bigtop Manager administrators.
- All administrative REST APIs and MCP endpoints require a valid HTTP JWT configured under `bigtop-manager.security.http.jwt.*`.
- Operators **must** configure a strong, randomly generated `BIGTOP_MANAGER_JWT_SECRET` in production and keep `allow-default-secret: false`.
- Authenticated administrators are trusted to manage cluster hosts, services, and configurations.

### 2. Server-to-Agent gRPC Control Plane

- **Trust boundary**: The network between `bigtop-manager-server` and `bigtop-manager-agent` (default port `8835`) is treated as **untrusted** unless cryptographically authenticated and encrypted.
- Every incoming gRPC RPC on the Agent is gated by a **fail-closed** outermost `AuthInterceptor` before `TaskInterceptor` or any business gRPC service executes.
- Supported modes (`bigtop-manager.security.grpc.mode`):
  - `jwt` (**default**): One-way TLS (Server verifies Agent certificate) + per-call short-lived asymmetric JWT (`Ed25519`/`EdDSA` or `RSA`/`RS256`, default 60s TTL, `iss`/`aud`/`exp`/`iat` and `jti` anti-replay). Agents hold only the public key (`jwt-public.pem`), preventing a compromised Agent from forging requests to other Agents.
  - `mtls`: Mutual TLS with `ClientAuth.REQUIRE` enforced automatically on the Agent Netty server, plus optional client certificate CN allowlisting (`allowed-client-cns`).
  - `jwt-notls`: Asymmetric JWT over plaintext, intended **only** for development/testing or isolated private networks where TLS certificates are not yet provisioned.
- **Network binding**: `grpc.server.address` defaults to `127.0.0.1` to prevent accidental exposure on all interfaces (`0.0.0.0`). In multi-node deployments, bind `GRPC_ADDRESS` to the host's private management network interface (automatically configured during Server SSH agent provisioning).

### 3. Agent Execution Privileges & Defense in Depth

- By design, `bigtop-manager-agent` executes stack lifecycle operations (package installation, configuration, service start/stop) on managed hosts, typically with elevated OS privileges.
- Defense-in-depth controls on the Agent:
  - `StackExecutor` restricts reflective invocation to standard lifecycle methods and methods explicitly annotated with `@CustomCommand`.
  - OS account lookups (`LinuxAccountUtils`) validate POSIX account names and invoke system utilities directly without shell interpolation (`sh -c`).

### 4. Operator Responsibilities (Out of Scope When Misconfigured)

The following are operational security requirements and are **not** considered vulnerabilities in Bigtop Manager when violated by the deployment:

- Exposing Server HTTP or Agent gRPC ports to the public internet without network ACLs/firewalls or disabling TLS (`jwt-notls`) on untrusted networks.
- Compromised host OS / root access on the Server host, or leaked private keys (`jwt-private.pem`, `*.key`) due to weak file permissions (private keys should be `chmod 600`).
- Malicious actions performed by an already-authenticated Bigtop Manager administrator.
