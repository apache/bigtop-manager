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

### Security Configuration
Configure the HTTP JWT secret (for Web UI / REST API / MCP) and optionally select the gRPC security mode in `conf/application.yml` on the Server node only (no manual Agent setup required):

```yaml
bigtop-manager:
  security:
    http:
      jwt:
        secret: "CHANGE_ME_TO_A_STRONG_RANDOM_SECRET" # or set env var BIGTOP_MANAGER_JWT_SECRET
    grpc:
      # Supported modes: jwt (default, one-way TLS + asymmetric JWT) | mtls (mutual TLS)
      mode: jwt
      certs-dir: conf/certs
      # Automatically generate missing keys/CA/client certs on startup (existing files are never overwritten)
      auto-generate-certs: true
```

* **Zero-touch default**: On first startup, Server automatically generates any missing Ed25519 JWT keys and self-signed CA/client certificates in `conf/certs`. When adding hosts via the Web UI, Server automatically issues per-host `agent.crt`/`agent.key` and syncs all required credentials (`jwt-public.pem`, `ca.crt`, `agent.crt`, `agent.key`, `conf/grpc-security.env`) to each Agent over SSH.
* **External PKI (optional)**: Pre-place your own certificates in `conf/certs` (without `ca.key` on the Server) and optionally set `auto-generate-certs: false`. Existing files are never overwritten.

See [Architecture](./architecture.md) and [SECURITY.md](../../SECURITY.md) for full details.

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