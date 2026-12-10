# Architecture and Design

## Hierarchical Architecture System
![Architecture](https://github.com/user-attachments/assets/1425d981-f6a2-4bb6-b0a6-a76f0969b99a)
### Interface Layer
* **Functional Modules**:
    * **REST API**: Provide HTTP interfaces that comply with the OpenAPI 3.0 specification.
    * **Web UI**: An interactive management interface based on Vue 3.
* **Interaction Protocol**: All interface requests are transmitted via HTTP.

### Core Layer
| Module | Responsibility Description                                                                      |
|--------|-------------------------------------------------------------------------------------------------|
| Server | Cluster metadata management, Job scheduling, and global state maintenance                       |
| Agent  | Host-level service lifecycle management (deployment/start-stop/configuration)                   |
| LLM    | Generate intelligent operation and maintenance suggestions based on natural language processing |
| Stack  | Define component stacks                                                                         |
| gRPC   | Implement a two-way communication protocol between the Server and the Agent                     |
| Job    | A task execution unit that records operation status and logs                                    |

### Component Layer
* **Supported Components**: Include but not limited to ZooKeeper/Hadoop/Kafka, etc.
* **Extension Mechanism**: Define installation scripts and configuration templates for new components through the Stack module.

## Cluster Topology Rules
![Cluster](https://github.com/user-attachments/assets/fc0f3050-d66c-4c04-a258-11290f556a28)
### Deployment Constraints
* **Service Instances**:
    * The Server runs in a single-instance mode on the Host.
    * At most one Agent instance can be deployed on each Host.
* **Resource Allocation**:
    * Each Host can only join one cluster.
    * The Agent is responsible for managing all components within the Host.
* **Communication Path**:
```mermaid
graph TD
    Server-->|Management|Cluster-A
    Server-->|Management|Cluster-B
    Cluster-A-->|Agent|Host-1
    Cluster-A-->|Agent|Host-2
    Cluster-B-->|Agent|Host-3
```

## Job Processing Flow
![Command](https://github.com/user-attachments/assets/7262b8a8-e8a2-420c-b642-c0838bcf6591)
### Instruction Execution Phase
* **Request Reception**:
    * Users initiate operation requests (such as starting Kafka) through the REST API or Web UI.
    * After the Server verifies the permissions, it creates the corresponding Job record.
* **Job Scheduling**:
```mermaid
graph LR
    A[Job Enqueue] --> B(Job Queue)
    B --> C{Scheduling Strategy}
    C -->|FIFO| D[Split Task]
    D --> E[Distribute to Agent via gRPC]
```
* **Script Execution**:
    * The Agent loads the corresponding script in the Stack.
    * Execution logs are written to the local log file in real time.

### State Management Mechanism
| State Type        | Trigger Condition                      | Handling Strategy             |
|-------------------|----------------------------------------|-------------------------------|
| PENDING           | Task created but not scheduled         | Wait for invocation           |
| RUNNING           | Task has been issued to the Agent      | Monitor the timeout threshold |
| SUCCESSFUL/FAILED | The Agent returns the execution result | Update component status       |
| CANCELED          | The preceding task fails               | Cancel subsequent tasks       |

## gRPC Security Architecture

The Server-to-Agent gRPC control plane is protected by a **fail-closed** outermost `AuthInterceptor` (executed before `TaskInterceptor` and all gRPC service handlers) together with optional or mandatory TLS transport encryption. Static shared tokens are not used.

### Supported Authentication Modes

Configure `bigtop-manager.security.grpc.mode` and `certs-dir` on Server and Agent:

| Mode | Transport Layer | Authentication Mechanism | Recommended Use Case |
|------|-----------------|--------------------------|----------------------|
| `jwt-notls` | Plaintext (no TLS) | Server signs a short-lived asymmetric JWT (`Ed25519`/`EdDSA` or `RSA`/`RS256`, default 60s TTL, unique `jti`) per RPC using its private key; Agent verifies signature, `iss`/`aud`/`exp`/`iat`, and `jti` anti-replay using only the public key. | Development/testing or isolated private networks where TLS certificates are not yet deployed. |
| `jwt` (default) | One-way TLS **enabled automatically** | Same short-lived asymmetric JWT verification over an encrypted one-way TLS channel (Server verifies Agent certificate via `ca.crt`). | Production default: encrypts traffic, prevents lateral movement if an Agent host is compromised (Agents hold no signing secret), and avoids managing Server client certs. |
| `mtls` | Mutual TLS **enabled automatically** (`ClientAuth.REQUIRE`) | TLS handshake enforces mutual X.509 certificate validation; Agent `AuthInterceptor` additionally verifies `SSLSession` peer certificates and optional `allowed-client-cns` allowlist. | Strict compliance environments requiring transport-layer mutual certificate authentication. |

```mermaid
sequenceDiagram
    participant S as Bigtop Manager Server
    participant A as Bigtop Manager Agent (AuthInterceptor)
    alt mode = jwt-notls
        S->>A: gRPC call (plaintext) + Authorization: Bearer <short-lived asymmetric JWT>
        A->>A: Verify signature (public key), exp/iat, iss/aud, jti anti-replay
    else mode = jwt (default)
        S->>A: One-way TLS handshake (Server verifies Agent cert via CA)
        S->>A: gRPC call + Authorization: Bearer <short-lived asymmetric JWT>
        A->>A: Verify signature (public key), exp/iat, iss/aud, jti anti-replay
    else mode = mtls
        S->>A: Mutual TLS handshake (both sides verify X.509 certs via CA)
        S->>A: gRPC call over mTLS channel
        A->>A: Confirm verified peer X.509 certificate & optional CN allowlist
    end
    A->>A: Forward to TaskInterceptor & gRPC service
```

### Key & Certificate Provisioning Example

Generate an Ed25519 key pair for `jwt` mode (PEM files are automatically reloaded when modified):

```bash
openssl genpkey -algorithm ED25519 -out jwt-private.pem
openssl pkey -in jwt-private.pem -pubout -out jwt-public.pem
chmod 600 jwt-private.pem
```

Place keys/certificates in `bigtop-manager.security.grpc.certs-dir` (`GRPC_CERTS_DIR`) using conventional filenames (individual `jwt.*` / `tls.*` path overrides remain supported):

- **Server (`GRPC_CERTS_DIR`)**: `jwt-private.pem` (Server only), `jwt-public.pem`, and optionally `ca.crt`, `server-client.crt`, `server-client.key` (PKCS#8, `chmod 600`).
- **Automatic Agent Provisioning**: When adding hosts via Server SSH provisioning (`setup-agent.sh`), the Server automatically pushes `jwt-public.pem` (and `ca.crt` when TLS is enabled) into `<agent>/conf/certs/` and writes `<agent>/conf/grpc-security.env` (sourced automatically by `bin/agent.sh`), eliminating manual per-host JWT configuration.
- **Agent TLS/mTLS (`GRPC_CERTS_DIR`)**: `agent.crt`, `agent.key` (PKCS#8, `chmod 600`), and `ca.crt`. In `mtls` mode, Agent automatically enforces `ClientAuth.REQUIRE` on the Netty gRPC server.

### Defense in Depth

- **Agent Binding**: `grpc.server.address` defaults to `127.0.0.1` for safety; during multi-node Server SSH provisioning, `GRPC_ADDRESS` is automatically set to the host's management address in `conf/grpc-security.env`.
- **Custom Command Allowlist**: `StackExecutor` restricts reflective invocation to standard lifecycle methods (`add`, `configure`, `start`, `stop`, `status`, `prepare`, `init`, `clean`, `check`) or methods explicitly annotated with `@CustomCommand`.
- **OS Account Lookup Hardening**: `LinuxAccountUtils` validates POSIX account names and executes `id -u` / `getent group` directly without invoking `sh -c`.