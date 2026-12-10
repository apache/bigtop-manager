# 架构与设计

## 分层架构体系
![Architecture](https://github.com/user-attachments/assets/1425d981-f6a2-4bb6-b0a6-a76f0969b99a)
### 接口层（Interface Layer）
* **功能模块**：
    * **REST API**：提供符合 OpenAPI 3.0 规范的HTTP接口
    * **Web UI**：基于 Vue 3 的交互式管理界面
* **交互协议**：所有接口请求均通过 HTTP 传输

### 核心层（Core Layer）
| 模块     | 职责描述                       |
|--------|----------------------------|
| Server | 集群元数据管理、Job调度、全局状态维护       |
| Agent  | 主机级服务生命周期管理（部署/启停/配置）      |
| LLM    | 基于自然语言处理的智能运维建议生成          |
| Stack  | 组件栈定义                      |
| gRPC   | 实现 Server 与 Agent 间的双向通信协议 |
| Job    | 任务执行单元，记录操作状态与日志           |

### 组件层（Component Layer）
* **支持组件**：包括但不限于: ZooKeeper/Hadoop/Kafka 等
* **扩展机制**：通过 Stack 模块定义新组件的安装脚本与配置模板

## 集群拓扑规则
![Cluster](https://github.com/user-attachments/assets/fc0f3050-d66c-4c04-a258-11290f556a28)
### 部署约束
* **服务实例**：
    * Server 以单实例模式运行于 Host
    * 每个 Host 最多部署一个 Agent 实例
* **资源分配**：
    * 每个 Host 仅可加入一个集群
    * Agent 负责管理 Host 内的所有组件
* **通信路径**：
```mermaid
graph TD
    Server-->|Management|Cluster-A
    Server-->|Management|Cluster-B
    Cluster-A-->|Agent|Host-1
    Cluster-A-->|Agent|Host-2
    Cluster-B-->|Agent|Host-3
```

## 任务处理流程
![Command](https://github.com/user-attachments/assets/7262b8a8-e8a2-420c-b642-c0838bcf6591)
### 指令执行阶段
* **请求接收**：
    * 用户通过 REST API 或 Web UI 发起操作请求（如启动 Kafka）
    * Server 验证权限后创建对应Job记录
* **任务调度**：
```mermaid
graph LR
    A[Job Enqueue] --> B(Job Queue)
    B --> C{Scheduling Strategy}
    C -->|FIFO| D[Split Task]
    D --> E[Distribute to Agent via gRPC]
```
* **脚本执行**：
    * Agent 加载 Stack 中对应的脚本
    * 执行日志实时写入本地 Log 文件

### 状态管理机制
| 状态类型              | 触发条件           | 处理策略   |
|-------------------|----------------|--------|
| PENDING           | Task 创建未调度     | 等待调用   |
| RUNNING           | Task 已下发 Agent | 监听超时阈值 |
| SUCCESSFUL/FAILED | Agent 返回执行结果   | 更新组件状态 |
| CANCELED          | 前置任务失败         | 取消后续任务 |

## gRPC 安全架构

Server 与 Agent 之间的 gRPC 控制面采用 **Fail-Closed（未配齐即拒绝）** 的最外层 `AuthInterceptor`（在 `TaskInterceptor` 及所有业务服务之前执行），并结合可选或强制的 TLS 传输层加密。系统不使用静态共享 Token。

### 支持的认证模式

在 Server 和 Agent 上仅需配置 `bigtop-manager.security.grpc.mode` 与 `certs-dir`：

| 模式 | 传输层（TLS） | 认证机制 | 适用场景 |
|------|--------------|----------|----------|
| `jwt-notls` | 明文（不开启 TLS） | Server 使用私钥为每次 RPC 实时签发短期非对称 JWT（支持 `Ed25519`/`EdDSA` 或 `RSA`/`RS256`，默认 60 秒有效，携带唯一 `jti`）；Agent 仅持有公钥，校验签名、`iss`/`aud`/`exp`/`iat` 及 `jti` 防重放。 | 开发/测试或暂未部署 TLS 证书的隔离内网环境。 |
| `jwt`（默认） | **自动开启单向 TLS** | 在单向 TLS 加密通道上执行上述短期非对称 JWT 验签（Server 通过 `ca.crt` 校验 Agent 证书）。 | 生产默认推荐：全链路加密且单台 Agent 被攻破时无私钥泄露风险（防横向渗透），无需维护 Server 客户端证书。 |
| `mtls` | **自动开启双向 mTLS**（`ClientAuth.REQUIRE`） | TLS 握手阶段完成双向 X.509 证书互验；Agent 的 `AuthInterceptor` 二次强制校验 `SSLSession` 对端证书及可选的 `allowed-client-cns` 白名单。 | 金融/政企等要求传输层双向证书认证的强合规环境。 |

```mermaid
sequenceDiagram
    participant S as Bigtop Manager Server
    participant A as Bigtop Manager Agent (AuthInterceptor)
    alt mode = jwt-notls
        S->>A: gRPC 明文请求 + Authorization: Bearer <短期非对称 JWT>
        A->>A: 公钥验签、校验 exp/iat、iss/aud 与 jti 防重放
    else mode = jwt（默认）
        S->>A: 单向 TLS 握手（Server 通过 CA 校验 Agent 证书）
        S->>A: gRPC 请求 + Authorization: Bearer <短期非对称 JWT>
        A->>A: 公钥验签、校验 exp/iat、iss/aud 与 jti 防重放
    else mode = mtls
        S->>A: 双向 mTLS 握手（双方通过 CA 互验 X.509 证书）
        S->>A: 通过 mTLS 加密通道发送 gRPC 请求
        A->>A: 二次确认已验证的客户端 X.509 证书及可选 CN 白名单
    end
    A->>A: 放行至 TaskInterceptor 与业务 gRPC 服务
```

### 密钥与证书生成示例

为 `jwt` 模式生成 Ed25519 非对称密钥对（密钥文件支持按修改时间热重载）：

```bash
openssl genpkey -algorithm ED25519 -out jwt-private.pem
openssl pkey -in jwt-private.pem -pubout -out jwt-public.pem
chmod 600 jwt-private.pem
```

通过 `bigtop-manager.security.grpc.certs-dir`（`GRPC_CERTS_DIR`）按约定文件名自动发现证书与密钥（也保留各 `jwt.*` / `tls.*` 单项路径覆盖）：

- **Server 端（`GRPC_CERTS_DIR`）**：放置 `jwt-private.pem`（仅 Server 持有）、`jwt-public.pem`，以及可选的 `ca.crt`、`server-client.crt`、`server-client.key`（PKCS#8 格式，`chmod 600`）；
- **Agent 自动下发**：通过 Server 添加主机并 SSH 安装 Agent（`setup-agent.sh`）时，Server 会自动将 `jwt-public.pem`（开启 TLS 时含 `ca.crt`）推送到 `<agent>/conf/certs/`，并生成 `<agent>/conf/grpc-security.env`（`bin/agent.sh` 启动/重启时自动加载），无需手工逐台配置 Agent；
- **Agent TLS/mTLS（`GRPC_CERTS_DIR`）**：放置 `agent.crt`、`agent.key`（PKCS#8 格式，`chmod 600`）和 `ca.crt`；`mtls` 模式下 Agent 会自动强制开启 `ClientAuth.REQUIRE`。

### 纵深防御措施

- **Agent 监听地址收敛**：`grpc.server.address` 默认绑定 `127.0.0.1` 避免意外暴露全网卡；通过 Server SSH 部署多节点 Agent 时，会自动在 `conf/grpc-security.env` 中将 `GRPC_ADDRESS` 设置为该节点的管理地址。
- **自定义命令白名单**：`StackExecutor` 反射调用仅允许标准生命周期方法（`add`/`configure`/`start`/`stop`/`status`/`prepare`/`init`/`clean`/`check`）以及显式标注 `@CustomCommand` 的方法。
- **系统账号检测加固**：`LinuxAccountUtils` 强制校验 POSIX 账号名合法性，并直接调用 `id -u` / `getent group`，不再通过 `sh -c` 拼接执行。