#!/usr/bin/env python3
"""Local encrypted CTP secret store.

Secrets are stored as an AES-256-CBC/PBKDF2 encrypted JSON file. The master key
is a separate root-only file; it is never committed and never printed.

Examples:
  ctp_secrets.py init-key --key /etc/quantlink-fin/shadow/secrets/ctp.key
  ctp_secrets.py init --file ... --key ...
  ctp_secrets.py import-cfg --file ... --key ... --account TEST-GUOSHENG \
      --config /etc/quantlink-fin/shadow/ctp/ors_server_guosheng.cfg
  ctp_secrets.py list --file ... --key ...
  ctp_secrets.py render --file ... --key ... --account TEST-GUOSHENG \
      --template .../ors_server_guosheng.cfg.tpl --out /run/quantlink-fin/ors-guosheng.cfg

The encrypted file and key must be readable only by the quantlink service user.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path

CFG_KEYS = {
    "PASSWORD": "password",
    "AUTH_CODE": "authCode",
    "INVESTOR_ID": "investorId",
    "BROKER_ID": "brokerId",
    "FRONT_ADDR_ORS": "frontTrader",
    "FRONT_ADDR_MD": "frontMarket",
}
SECRET_KEYS = ("password", "authCode")


def fail(message: str) -> "NoReturn":
    print(f"ctp_secrets: {message}", file=sys.stderr)
    raise SystemExit(2)


def run_openssl(args: list[str], input_bytes: bytes | None = None) -> bytes:
    command = ["openssl", "enc", *args]
    result = subprocess.run(command, input=input_bytes, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE)
    if result.returncode != 0:
        fail(result.stderr.decode("utf-8", "replace").strip() or "openssl failed")
    return result.stdout


def decrypt(path: Path, key: Path) -> dict:
    if not path.exists():
        return {}
    raw = run_openssl([
        "-d", "-aes-256-cbc", "-pbkdf2", "-iter", "200000",
        "-pass", f"file:{key}", "-in", str(path),
    ])
    return json.loads(raw.decode("utf-8"))


def encrypt(path: Path, key: Path, data: dict) -> None:
    raw = json.dumps(data, ensure_ascii=False, indent=2, sort_keys=True).encode("utf-8")
    encrypted = run_openssl([
        "-aes-256-cbc", "-pbkdf2", "-iter", "200000", "-salt",
        "-pass", f"file:{key}",
    ], raw)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_bytes(encrypted)
    os.chmod(tmp, 0o600)
    tmp.replace(path)


def require_key(key: Path) -> None:
    if not key.exists():
        fail(f"master key not found: {key}")
    if os.stat(key).st_mode & 0o007:
        fail(f"master key permissions too open: {key} (expected 0640 or 0600)")


def cmd_init_key(args: argparse.Namespace) -> None:
    key = Path(args.key)
    key.parent.mkdir(parents=True, exist_ok=True)
    if key.exists() and not args.force:
        fail(f"key already exists: {key}")
    value = subprocess.check_output(["openssl", "rand", "-base64", "48"])
    key.write_bytes(value)
    os.chmod(key, 0o600)
    print(f"created {key}")


def cmd_init(args: argparse.Namespace) -> None:
    key = Path(args.key)
    require_key(key)
    encrypt(Path(args.file), key, {})
    print(f"initialized {args.file}")


def parse_cfg(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    pattern = re.compile(r"^\s*([A-Z_]+)\s*=\s*(.*?)\s*$")
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        match = pattern.match(line)
        if match and match.group(1) in CFG_KEYS:
            values[CFG_KEYS[match.group(1)]] = match.group(2).strip()
    return values


def cmd_import_cfg(args: argparse.Namespace) -> None:
    key = Path(args.key)
    require_key(key)
    source = Path(args.config)
    if not source.exists():
        fail(f"config not found: {source}")
    data = decrypt(Path(args.file), key)
    values = parse_cfg(source)
    if not values.get("password"):
        fail(f"PASSWORD not found in {source}")
    data[args.account] = {
        **values,
        "updatedAt": __import__("datetime").datetime.now(
            __import__("datetime").timezone.utc).isoformat(),
    }
    encrypt(Path(args.file), key, data)
    print(f"imported {args.account} from {source}")


def cmd_set(args: argparse.Namespace) -> None:
    key = Path(args.key)
    require_key(key)
    data = decrypt(Path(args.file), key)
    account = data.setdefault(args.account, {})
    if args.password is not None:
        account["password"] = args.password
    if args.auth_code is not None:
        account["authCode"] = args.auth_code
    if args.investor_id is not None:
        account["investorId"] = args.investor_id
    if args.broker_id is not None:
        account["brokerId"] = args.broker_id
    if args.front_trader is not None:
        account["frontTrader"] = args.front_trader
    if args.front_market is not None:
        account["frontMarket"] = args.front_market
    if getattr(args, "password_stdin", False):
        # one line from stdin: keeps the secret out of argv and shell history
        password = sys.stdin.readline().rstrip("\r\n")
        if not password:
            fail("empty password on stdin")
        account["password"] = password
    encrypt(Path(args.file), key, data)
    print(f"updated {args.account}")


def cmd_list(args: argparse.Namespace) -> None:
    key = Path(args.key)
    require_key(key)
    data = decrypt(Path(args.file), key)
    for account, values in sorted(data.items()):
        print(f"{account}\t"
              f"investor={values.get('investorId', '')}\t"
              f"broker={values.get('brokerId', '')}\t"
              f"password={'set' if values.get('password') else 'missing'}\t"
              f"authCode={'set' if values.get('authCode') else 'missing'}")


def cmd_secure_template(args: argparse.Namespace) -> None:
    source = Path(args.config)
    output = Path(args.out)
    text = source.read_text(encoding="utf-8", errors="replace")
    for cfg_key, secret_key in CFG_KEYS.items():
        if secret_key in SECRET_KEYS:
            placeholder = "__AUTH_CODE__" if secret_key == "authCode" else "__PASSWORD__"
            text = re.sub(
                rf"(?m)^(\s*{cfg_key}\s*=\s*).*$",
                rf"\g<1>{placeholder}",
                text,
            )
    output.write_text(text, encoding="utf-8")
    os.chmod(output, 0o600)
    print(f"wrote {output}")


def cmd_render(args: argparse.Namespace) -> None:
    key = Path(args.key)
    require_key(key)
    data = decrypt(Path(args.file), key)
    values = data.get(args.account)
    if values is None:
        fail(f"unknown account: {args.account}")
    text = Path(args.template).read_text(encoding="utf-8", errors="replace")
    replacements = {
        "__PASSWORD__": values.get("password", ""),
        "__AUTH_CODE__": values.get("authCode", ""),
        "__INVESTOR_ID__": values.get("investorId", ""),
        "__BROKER_ID__": values.get("brokerId", ""),
        "__FRONT_TRADER__": values.get("frontTrader", ""),
        "__FRONT_MARKET__": values.get("frontMarket", ""),
    }
    for placeholder, value in replacements.items():
        text = text.replace(placeholder, value)
    output = Path(args.out)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(text, encoding="utf-8")
    os.chmod(output, 0o600)
    print(f"rendered {output}")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    default_root = os.environ.get("QF_CONFIG_ROOT")
    if not default_root and os.environ.get("QF_DEPLOY_ENV"):
        default_root = f"/etc/quantlink-fin/{os.environ['QF_DEPLOY_ENV']}"
    parser.add_argument("--file", default=f"{default_root}/secrets/ctp.enc" if default_root else None)
    parser.add_argument("--key", default=f"{default_root}/secrets/ctp.key" if default_root else None)
    sub = parser.add_subparsers(dest="command", required=True)

    init_key = sub.add_parser("init-key")
    init_key.add_argument("--force", action="store_true")
    init_key.set_defaults(func=cmd_init_key)

    init = sub.add_parser("init")
    init.set_defaults(func=cmd_init)

    imp = sub.add_parser("import-cfg")
    imp.add_argument("--account", required=True)
    imp.add_argument("--config", required=True)
    imp.set_defaults(func=cmd_import_cfg)

    set_cmd = sub.add_parser("set")
    set_cmd.add_argument("--account", required=True)
    set_cmd.add_argument("--password")
    set_cmd.add_argument("--auth-code")
    set_cmd.add_argument("--investor-id")
    set_cmd.add_argument("--broker-id")
    set_cmd.add_argument("--front-trader", help="trader front, e.g. tcp://host:port")
    set_cmd.add_argument("--front-market",
                         help="market-data front(s); CTP takes several separated by ';'")
    set_cmd.add_argument("--password-stdin", action="store_true",
                         help="read the password from stdin instead of --password")
    set_cmd.set_defaults(func=cmd_set)

    ls = sub.add_parser("list")
    ls.set_defaults(func=cmd_list)

    template = sub.add_parser("secure-template")
    template.add_argument("--config", required=True)
    template.add_argument("--out", required=True)
    template.set_defaults(func=cmd_secure_template)

    render = sub.add_parser("render")
    render.add_argument("--account", required=True)
    render.add_argument("--template", required=True)
    render.add_argument("--out", required=True)
    render.set_defaults(func=cmd_render)
    return parser


def main() -> None:
    parser = build_parser()
    args = parser.parse_args()
    if not args.file or not args.key:
        parser.error("--file/--key or QF_CONFIG_ROOT/QF_DEPLOY_ENV is required")
    args.func(args)


if __name__ == "__main__":
    main()
