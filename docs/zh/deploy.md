# 安装与启动
## 安装包部署
```bash
# 解压安装包（注意正确解压参数）
tar zxvf apache-bigtop-manager-1.0.0-SNAPSHOT-server.tar.gz -C /opt

# 进入部署目录
cd /opt/bigtop-manager-server
```

## 配置文件修改
```bash
# 进入部署目录
cd /opt/bigtop-manager-server

# 修改配置文件（替换所有占位符）
sed -e "s|org.postgresql.Driver|com.mysql.cj.jdbc.Driver|g" \
    -e "s|jdbc:postgresql://localhost:5432|jdbc:mysql://YOUR_MYSQL_IP:3306|g" \
    -e "s|username: postgres|username: YOUR_USER_NAME|g" \
    -e "s|password: postgres|password: YOUR_PASSWORD|g" \
    -i.bak conf/application.yml  # 自动生成备份文件
```

### 服务端口配置（可选）
```yaml
# conf/application.yml 末尾添加
server:
  port: 8080  # 修改为实际需要的端口，默认为8080
```

### 认证配置
在 Server 的 `conf/application.yml` 中配置 Web UI、REST API 和 MCP 使用的必填 HTTP JWT 密钥（长度至少为 32 字节 / 256-bit；缺失或不足 32 字节时 Server 会在启动阶段直接报错退出），并选择 Server 与 Agent 之间的 gRPC 认证模式：

```yaml
bigtop-manager:
  auth:
    jwt:
      secret: ${BIGTOP_MANAGER_JWT_SECRET:}
grpc:
  auth:
    mode: jwt
    certs-dir: conf/certs
    auto-generate-certs: true
```

启动 Server 前先生成一个随机密钥并通过 `BIGTOP_MANAGER_JWT_SECRET` 环境变量传入：

```bash
export BIGTOP_MANAGER_JWT_SECRET=$(openssl rand -hex 32)
```

请妥善保存生成的密钥，并在后续重启时持续使用同一个值（否则已签发的登录 Token 将全部失效）。

默认的 `jwt` 模式通过 TLS 传输 JWT；`mtls` 模式使用双向 TLS。启用 `auto-generate-certs` 后，Server 会在启动时初始化所选模式所需的凭据。若 CA 签名密钥由 Server 管理，通过 SSH 安装 Agent 时也会为各节点签发证书。

由 Server 签发 Agent 证书时，目标主机需要安装 `openssl`：它在本地生成 Agent TLS 私钥，并将签名的证书请求发送给 Server；私钥不会离开目标主机。当前 SSH 客户端不验证主机密钥，部署环境须保障 SSH 目标主机身份可信。

在 JWT 模式下，Agent 的 `grpc.auth.jwt.audience`（`GRPC_AUTH_JWT_AUDIENCE`）必须与在 Server 中登记的主机名一致。通过 SSH 安装时会自动设置该值。

如使用自备证书，将 `auto-generate-certs` 设为 `false`，并在 Server 和 Agent 的证书目录中放置 `ca.crt`。安装前在各 Agent 上放置 `agent.crt` 和 `agent.key`。Server 端在 `mtls` 模式下需提供 `server-client.crt` 和 `server-client.key`，在 `jwt` 模式下需提供 `jwt-private.pem` 和 `jwt-public.pem`；通过 SSH 安装时会将 `jwt-public.pem` 同步给 Agent。

## 创建MySQL用户及授权
```sql
-- 创建数据库（若需降低密码策略可先执行第二行）
CREATE DATABASE bigtop_manager;
-- SET GLOBAL validate_password_policy = LOW;  -- 测试环境可临时降低密码策略

-- 创建用户（替换YOUR_USER_NAME/YOUR_IP/YOUR_PASSWORD）
CREATE USER 'YOUR_USER_NAME'@'YOUR_IP' IDENTIFIED BY 'YOUR_PASSWORD';

-- 授权（建议根据实际需求缩小权限范围）
GRANT ALL PRIVILEGES ON bigtop_manager.* TO 'YOUR_USER_NAME'@'YOUR_IP';
FLUSH PRIVILEGES;
```

## 数据库初始化
```bash
# 进入部署目录
cd /opt/bigtop-manager-server

# 执行DDL脚本（注意密码参数格式）
mysql -h YOUR_MYSQL_IP -P 3306 -u YOUR_USER_NAME -pYOUR_PASSWORD < ddl/MySQL-DDL-CREATE.sql
```

## 下载MySQL驱动
```bash
# 进入部署目录
cd /opt/bigtop-manager-server

# 或官方源
wget https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar -O libs/mysql-connector-j-8.0.33.jar

# 如果你在中国大陆（推荐阿里云镜像）
wget https://maven.aliyun.com/repository/central/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar -O libs/mysql-connector-j-8.0.33.jar
```

## 启动服务
```bash
# 进入部署目录
cd /opt/bigtop-manager-server

# 启动服务
./bin/server.sh start

# 或者在后台启动服务
nohup bin/server.sh start > /dev/null 2>&1 &
```

## 访问管理页面
* 地址：`http://YOUR_IP:8080/`
* 用户名：`admin`
* 密码：`admin`