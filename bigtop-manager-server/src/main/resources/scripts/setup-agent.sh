#!/bin/bash
#
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#    https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
#

set -e

[ $# -lt 3 ] && {
    info "Usage: $0 <dir_prefix> <repo_url> <grpc_port> [checksum_alg checksum_value staging_dir]"
    exit 1
}

USER=$(whoami)
GROUP=$(id -gn)

info() {
    echo $1 >> setup-agent.log 2>&1
}

error () {
    echo $1 >&2
    echo $1 >> setup-agent.log 2>&1
}

check_sudo() {
    # Refresh sudo privileges, currently only appears in openEuler24.03
    sudo visudo -c 2>/dev/null || true
    if ! sudo -n true 2>/dev/null; then
        error "User '$USER' doesn't have sudo privileges"
        exit 1
    fi
}

check_sudo

DIR_PREFIX="$1"
REPO_URL="$2"
GRPC_PORT="$3"
CHECK_ALG="${4:-}"
CHECK_VAL="${5:-}"
STAGING_DIR="${6:-./.grpc-auth}"
if [[ "$STAGING_DIR" != "./.grpc-auth" ]] \
    && [[ ! "$STAGING_DIR" =~ ^\./\.grpc-auth-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$ ]]; then
    error "Invalid gRPC authentication staging directory"
    exit 1
fi

TAR_FILE="${DIR_PREFIX}/bigtop-manager-agent.tar.gz"
TARGET_DIR="${DIR_PREFIX}/bigtop-manager-agent"
DOWNLOAD_URL="${REPO_URL}/bigtop-manager-agent.tar.gz"
PROCESS_NAME="org.apache.bigtop.manager.agent.BigtopManagerAgent"

validate_checksum() {
    local file="$1"
    case "${CHECK_ALG}" in
        MD5)   sum_cmd="md5sum" ;;
        SHA-1)  sum_cmd="sha1sum" ;;
        SHA-256) sum_cmd="sha256sum" ;;
        *) return 0 ;;  # Skip validation if no algorithm specified
    esac

    local calc_val=$($sum_cmd "$file" | awk '{print $1}')
    [ "$calc_val" = "$CHECK_VAL" ] || {
        error "Checksum mismatch: Expected ${CHECK_ALG}=$CHECK_VAL, Found=$calc_val"
        return 1
    }
}

# File handling with validation
handle_tar_file() {
    # Validate existing file
    if [ -f "$TAR_FILE" ]; then
        if [ -n "$CHECK_ALG" ]; then
            validate_checksum "$TAR_FILE" || {
                info "Removing invalid file: $TAR_FILE"
                rm -f "$TAR_FILE"
            }
        else
            info "Using existing file: $TAR_FILE"
            return 0
        fi
    fi

    # Download file
    info "Downloading agent tarball from $DOWNLOAD_URL to $TAR_FILE"
    if command -v wget &> /dev/null; then
        wget -q "$DOWNLOAD_URL" -O "$TAR_FILE"
    else
        curl -sL "$DOWNLOAD_URL" -o "$TAR_FILE"
    fi

    # Post-download validation
    if [ -n "$CHECK_ALG" ]; then
      info "Validating checksum"
      validate_checksum "$TAR_FILE" || {
          rm -f "$TAR_FILE"
          error "Downloaded file checksum validation failed"
          exit 1
      }
    fi
}

is_agent_deployed() {
    [ -s "${TARGET_DIR}/.deployed.sha256" ] \
        && [ -x "${TARGET_DIR}/bin/agent.sh" ] \
        && [ -s "${TARGET_DIR}/bin/env.sh" ] \
        && [ -s "${TARGET_DIR}/conf/application.yml" ] \
        && [ -s "${TARGET_DIR}/conf/logback-spring.xml" ] \
        && compgen -G "${TARGET_DIR}/libs/bigtop-manager-agent-*.jar" > /dev/null \
        && (cd "${TARGET_DIR}" && sha256sum -c --status .deployed.sha256)
}

generate_deploy_manifest() {
    (cd "${TARGET_DIR}" && find bin libs -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum) > "${TARGET_DIR}/.deployed.sha256.tmp"
    mv -f "${TARGET_DIR}/.deployed.sha256.tmp" "${TARGET_DIR}/.deployed.sha256"
}

deploy_agent() {
    if is_agent_deployed; then
        info "Agent already deployed at ${TARGET_DIR}"
        return 0
    fi
    handle_tar_file
    sudo mkdir -p "${TARGET_DIR}"
    sudo chown -R ${USER}:${GROUP} "${TARGET_DIR}"
    # Clean only immutable program dirs and manifest; preserve conf/certs and logs
    rm -rf "${TARGET_DIR}/bin" "${TARGET_DIR}/libs" "${TARGET_DIR}/.deployed.sha256" "${TARGET_DIR}/.deployed.sha256.tmp"
    tar -zxf "${TAR_FILE}" -C "${TARGET_DIR}" --strip-components=1
    generate_deploy_manifest
    if ! is_agent_deployed; then
        rm -f "${TARGET_DIR}/.deployed.sha256"
        error "Deployed agent directory integrity check failed at ${TARGET_DIR}"
        exit 1
    fi
}

provision_grpc_auth() {
    local staging_dir="$STAGING_DIR"
    [ -d "$staging_dir" ] || return 0

    mkdir -p "${TARGET_DIR}/conf/certs"
    if [ -f "${staging_dir}/jwt-public.pem" ]; then
        cp -f "${staging_dir}/jwt-public.pem" "${TARGET_DIR}/conf/certs/jwt-public.pem"
        chmod 644 "${TARGET_DIR}/conf/certs/jwt-public.pem"
    fi
    if [ -f "${staging_dir}/ca.crt" ]; then
        cp -f "${staging_dir}/ca.crt" "${TARGET_DIR}/conf/certs/ca.crt"
        chmod 644 "${TARGET_DIR}/conf/certs/ca.crt"
    fi
    if [ -f "${staging_dir}/agent.crt" ]; then
        cp -f "${staging_dir}/agent.crt" "${TARGET_DIR}/conf/certs/agent.crt"
        chmod 644 "${TARGET_DIR}/conf/certs/agent.crt"
    fi
    if [ -f "${staging_dir}/agent.key" ]; then
        (
            umask 077
            [ ! -e "${TARGET_DIR}/conf/certs/agent.key" ] || chmod 600 "${TARGET_DIR}/conf/certs/agent.key"
            cp -f "${staging_dir}/agent.key" "${TARGET_DIR}/conf/certs/agent.key"
            chmod 600 "${TARGET_DIR}/conf/certs/agent.key"
        )
    fi
    if [ -f "${staging_dir}/grpc-auth.env" ]; then
        cp -f "${staging_dir}/grpc-auth.env" "${TARGET_DIR}/conf/grpc-auth.env"
        chmod 600 "${TARGET_DIR}/conf/grpc-auth.env"
    fi
    rm -rf "$staging_dir"
}

require_nonempty_file() {
    local file_path="$1"
    local label="$2"
    if [ ! -s "$file_path" ]; then
        error "Missing or empty required gRPC authentication file (${label}): ${file_path}"
        return 1
    fi
}

validate_grpc_auth() {
    (
        if [ -f "${TARGET_DIR}/conf/grpc-auth.env" ]; then
            # shellcheck disable=SC1091
            source "${TARGET_DIR}/conf/grpc-auth.env"
        fi
        local auth_mode="${GRPC_AUTH_MODE:-jwt}"
        auth_mode=$(echo "$auth_mode" | tr '[:upper:]' '[:lower:]')
        local certs_dir="${GRPC_CERTS_DIR:-${TARGET_DIR}/conf/certs}"
        local jwt_pub="${GRPC_JWT_PUBLIC_KEY_PATH:-${certs_dir}/jwt-public.pem}"
        local ca_crt="${GRPC_TLS_TRUST_CERT_COLLECTION_PATH:-${certs_dir}/ca.crt}"
        local agent_crt="${GRPC_TLS_CERT_CHAIN_PATH:-${certs_dir}/agent.crt}"
        local agent_key="${GRPC_TLS_PRIVATE_KEY_PATH:-${certs_dir}/agent.key}"

        case "$auth_mode" in
            jwt)
                require_nonempty_file "$jwt_pub" "jwt-public.pem"
                require_nonempty_file "$agent_crt" "agent.crt"
                require_nonempty_file "$agent_key" "agent.key"
                ;;
            mtls)
                require_nonempty_file "$ca_crt" "ca.crt"
                require_nonempty_file "$agent_crt" "agent.crt"
                require_nonempty_file "$agent_key" "agent.key"
                ;;
            *)
                error "Unsupported GRPC_AUTH_MODE: ${auth_mode} (expected: jwt, mtls)"
                exit 1
                ;;
        esac
    )
}

start() {
    export GRPC_PORT="$GRPC_PORT"

    info "Prepare to start agent"
    if ! pgrep -f "${PROCESS_NAME}" > /dev/null; then
        info "Starting agent"
        nohup ${TARGET_DIR}/bin/agent.sh start --debug > /dev/null 2>>setup-agent.log &
        sleep 10
        if ! pgrep -f "${PROCESS_NAME}" > /dev/null; then
          error "Failed to start agent, please check the log"
          exit 1
        else
          info "Agent started successfully"
        fi
    else
        info "Agent is already running"
    fi
}

# Remove previous log file
rm -f setup-agent.log

# Log variables
info "DIR_PREFIX: $DIR_PREFIX"
info "REPO_URL: $REPO_URL"
info "GRPC_PORT: $GRPC_PORT"
info "CHECK_ALG: $CHECK_ALG"
info "CHECK_VAL: $CHECK_VAL"

# Run deployment
deploy_agent
provision_grpc_auth
validate_grpc_auth
start
