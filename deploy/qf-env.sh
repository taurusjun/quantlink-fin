#!/usr/bin/env bash
# Resolve and validate the deployment environment namespace.
#
# Source this file and call `qf_env_init [env]`; or run it as
# `deploy/qf-env.sh --env shadow` to print the exported values.
set -euo pipefail

qf_env_root() {
  local key="$1" base="$2" env="$3"
  local value="${!key:-}"
  if [[ -z "$value" ]]; then
    if [[ "$env" == "test" ]]; then
      echo "$key is required for test environment" >&2
      return 1
    fi
    value="$base/$env"
  fi
  value="${value%/}"
  case "$value" in
    ""|"/"|*"/../"*|*"/.."|".."|*"/./"*|*"/."|".")
      echo "$key contains invalid path: $value" >&2
      return 1
      ;;
  esac
  if [[ "$value" != /* ]]; then
    echo "$key must be absolute: $value" >&2
    return 1
  fi
  if [[ "$env" != "test" && "$value" != *"/$env" ]]; then
    echo "$key must end with /$env: $value" >&2
    return 1
  fi
  if [[ "$env" == "test" ]]; then
    case "$value" in
      /etc/quantlink-fin*|/var/lib/quantlink-fin*|/var/log/quantlink-fin*|/opt/quantlink-fin*|/var/backups/quantlink-fin*)
        echo "$key test root must not use a production base: $value" >&2
        return 1
        ;;
    esac
  fi
  export "$key=$value"
}

qf_env_init() {
  local env="${1:-${QF_DEPLOY_ENV:-}}"
  case "$env" in
    shadow|prod|test) ;;
    *)
      echo "QF_DEPLOY_ENV must be shadow, prod or test (got: ${env:-<missing>})" >&2
      return 1
      ;;
  esac
  export QF_DEPLOY_ENV="$env"
  qf_env_root QF_CONFIG_ROOT /etc/quantlink-fin "$env"
  qf_env_root QF_DATA_ROOT /var/lib/quantlink-fin "$env"
  qf_env_root QF_LOG_ROOT /var/log/quantlink-fin "$env"
  qf_env_root QF_OPT_ROOT /opt/quantlink-fin "$env"
  qf_env_root QF_BACKUP_ROOT /var/backups/quantlink-fin "$env"
}

qf_env_print() {
  printf 'export QF_DEPLOY_ENV=%q\n' "$QF_DEPLOY_ENV"
  printf 'export QF_CONFIG_ROOT=%q\n' "$QF_CONFIG_ROOT"
  printf 'export QF_DATA_ROOT=%q\n' "$QF_DATA_ROOT"
  printf 'export QF_LOG_ROOT=%q\n' "$QF_LOG_ROOT"
  printf 'export QF_OPT_ROOT=%q\n' "$QF_OPT_ROOT"
  printf 'export QF_BACKUP_ROOT=%q\n' "$QF_BACKUP_ROOT"
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  env_arg=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --env)
        [[ $# -ge 2 ]] || { echo "--env needs a value" >&2; exit 2; }
        env_arg="$2"
        shift 2
        ;;
      *)
        echo "usage: $0 [--env shadow|prod|test]" >&2
        exit 2
        ;;
    esac
  done
  qf_env_init "$env_arg"
  qf_env_print
fi
