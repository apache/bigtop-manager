# Installation
## Package Deployment
```bash
# Extract the installation package (note correct extraction parameters)
tar zxvf apache-bigtop-manager-1.0.0-SNAPSHOT-server.tar.gz -C /opt

# Enter deployment directory
cd /opt/bigtop-manager-server
```

## Configuration
```bash
# Enter deployment directory
cd /opt/bigtop-manager-server

# Modify configuration file (replace all placeholders)
sed -e "s|org.postgresql.Driver|com.mysql.cj.jdbc.Driver|g" \
    -e "s|jdbc:postgresql://localhost:5432|jdbc:mysql://YOUR_MYSQL_IP:3306|g" \
    -e "s|username: postgres|username: YOUR_USER_NAME|g" \
    -e "s|password: postgres|password: YOUR_PASSWORD|g" \
    -i.bak conf/application.yml  # Automatically generate backup file
```

### Optional Service Port Configuration
```yaml
# Add to the end of conf/application.yml
server:
  port: 8080  # Modify to desired port, default is 8080
```

### Authentication Configuration
Set the required HTTP JWT secret for the Web UI, REST API, and MCP (at least 32 bytes / 256 bits; the Server fails fast on startup if missing or shorter than 32 bytes), and select the Server-to-Agent gRPC mode in the Server's `conf/application.yml`:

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

Before starting the Server, generate a random secret and pass it via the `BIGTOP_MANAGER_JWT_SECRET` environment variable:

```bash
export BIGTOP_MANAGER_JWT_SECRET=$(openssl rand -hex 32)
```

Store the generated secret securely and reuse the same value across restarts (changing it invalidates existing login tokens).

Use `jwt` (the default) for JWT over TLS, or `mtls` for mutual TLS. When `auto-generate-certs` is enabled, the Server initializes the credentials for the selected mode on startup. If the Server manages the CA signing key, it also issues a certificate for each Agent installed over SSH.

For Server-issued Agent certificates, the target host needs `openssl`: it generates the Agent TLS private key locally and sends a signed certificate request to the Server. The private key remains on the target host. The SSH host identity must be protected by the deployment environment; the current SSH client does not verify host keys.

For JWT mode, the Agent's `grpc.auth.jwt.audience` (`GRPC_AUTH_JWT_AUDIENCE`) must match the hostname registered with the Server. SSH installation sets this value automatically.

To supply your own certificates, set `auto-generate-certs: false` and provide `ca.crt` in the Server's and Agents' certificate directories. Place `agent.crt` and `agent.key` on each Agent before installation. On the Server, provide `server-client.crt` and `server-client.key` for `mtls`, or `jwt-private.pem` and `jwt-public.pem` for `jwt`. In `jwt` mode, SSH installation copies `jwt-public.pem` to the Agents.

## Create MySQL User
```sql
-- Create database (execute the second line first if password policy needs adjustment)
CREATE DATABASE bigtop_manager;
-- SET GLOBAL validate_password_policy = LOW;  -- Temporarily lower password policy for testing environments

-- Create user (replace YOUR_USER_NAME/YOUR_IP/YOUR_PASSWORD)
CREATE USER 'YOUR_USER_NAME'@'YOUR_IP' IDENTIFIED BY 'YOUR_PASSWORD';

-- Grant privileges (recommend narrowing privileges based on requirements)
GRANT ALL PRIVILEGES ON bigtop_manager.* TO 'YOUR_USER_NAME'@'YOUR_IP';
FLUSH PRIVILEGES;
```

## Initialize Database
```bash
# Enter deployment directory
cd /opt/bigtop-manager-server

# Execute DDL script (note password parameter format)
mysql -h YOUR_MYSQL_IP -P 3306 -u YOUR_USER_NAME -pYOUR_PASSWORD < ddl/MySQL-DDL-CREATE.sql
```

## Download MySQL Driver
```bash
# Enter deployment directory
cd /opt/bigtop-manager-server

# Official repository
wget https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar -O libs/mysql-connector-j-8.0.33.jar

# For users in Mainland China (recommended Aliyun mirror)
wget https://maven.aliyun.com/repository/central/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar -O libs/mysql-connector-j-8.0.33.jar
```

## Start Service
```bash
# Enter deployment directory
cd /opt/bigtop-manager-server

# Start service
./bin/server.sh start

# Or run in background
nohup bin/server.sh start > /dev/null 2>&1 &
```

## 7. Admin Page
* Url: `http://YOUR_IP:8080/`
* Username: `admin`  
* Password: `admin`