#!/usr/bin/env python3
"""Read-only probe of the quote-center market-data service.

The service speaks WebSocket with JSON text frames; the message shapes are
documented in `docs/architecture/29-实时期权行情面板与异步曲面设计.md` §4.3.
This tool exists to verify a deployment: which message types arrive, how often,
whether a subscribed contract is being pushed at all, and whether the service
clock agrees with this host.

Everything it needs comes from the environment, so no address or credential is
stored in the repository:

    QF_MD_URL    ws://host:port
    QF_MD_USER   user name
    QF_MD_PWD    password

Usage:
    python tools/market-data/quote_center_probe.py --seconds 30 \
        --contract ag2702 --contract ag2702C11000
    python tools/market-data/quote_center_probe.py --audit plan.json \
        --seconds 120 --write-report audit.json

`--audit` answers one question: does the feed push a contract within the
current trading day? A contract whose last message carries an `ActionDay`
earlier than the newest one seen has not been updated by this feed even though
it was subscribed, so its last snapshot must not be treated as a live quote.

Exit codes: 0 no contract was left unpushed, 1 some were, 2 the probe could not run.
"""
from __future__ import annotations

import argparse
import collections
import json
import os
import sys
import time

# the service numbers its message types in the upper byte pair: 0x0008xxxx
MESSAGE_TYPES = {
    'HEARTBEAT_REQ': 0x00000001, 'HEARTBEAT_RSP': 0x00000002,
    'LOGIN_REQ': 0x00080001, 'LOGIN_RSP': 0x00080002,
    'SUB_REQ': 0x00080003, 'SUB_RSP': 0x00080004,
    'LOGOUT_REQ': 0x00080005, 'CONTRACT_STATUS': 0x00080006,
    'MARKET_DATA': 0x00080088,
}
NAMES = {value: name for name, value in MESSAGE_TYPES.items()}
HEARTBEAT_SECONDS = 15


def open_session():
    try:
        import websocket
    except ImportError:
        print('websocket-client is required: pip install websocket-client', file=sys.stderr)
        raise SystemExit(2)
    url = os.environ.get('QF_MD_URL')
    user = os.environ.get('QF_MD_USER')
    password = os.environ.get('QF_MD_PWD')
    missing = [name for name, value in
               (('QF_MD_URL', url), ('QF_MD_USER', user), ('QF_MD_PWD', password)) if not value]
    if missing:
        print('missing environment: ' + ', '.join(missing), file=sys.stderr)
        raise SystemExit(2)
    return websocket.create_connection(url, timeout=10, ping_interval=20), user, password


def send(socket, payload):
    socket.send(json.dumps(payload, separators=(',', ':')))


def receive_json(socket, seconds):
    socket.settimeout(seconds)
    try:
        raw = socket.recv()
    except Exception:
        return None, None
    try:
        return json.loads(raw), raw
    except ValueError:
        return None, raw


def login(socket, user, password):
    send(socket, {'MsgType': MESSAGE_TYPES['LOGIN_REQ'], 'UserName': user, 'Pwd': password})
    reply, raw = receive_json(socket, 8)
    if not isinstance(reply, dict) or reply.get('Code') != 0:
        print(f'login failed: {raw}', file=sys.stderr)
        raise SystemExit(2)
    print('login ok')


def subscribe(socket, plan):
    request = {'MsgType': MESSAGE_TYPES['SUB_REQ']}
    for market, codes in plan.items():
        request[str(market)] = list(codes)
    send(socket, request)
    _, raw = receive_json(socket, 8)
    print(f'subscribed to {sum(len(v) for v in plan.values())} contracts; reply: {raw}')


def logout(socket):
    try:
        send(socket, {'MsgType': MESSAGE_TYPES['LOGOUT_REQ']})
        receive_json(socket, 2)
    except Exception:
        pass
    try:
        socket.close()
    except Exception:
        pass


def seconds_of_day(stamp):
    text = str(stamp).zfill(12)
    try:
        return int(text[0:2]) * 3600 + int(text[2:4]) * 60 + int(text[4:6]) + int(text[6:12]) / 1e6
    except ValueError:
        return None


def sample(socket, seconds):
    """Collect the last message per contract, the message-type counts and the clock skew."""
    counts = collections.Counter()
    latest = {}
    lag_ms = []
    deadline = time.time() + seconds
    next_heartbeat = time.time() + HEARTBEAT_SECONDS
    socket.settimeout(1)
    while time.time() < deadline:
        if time.time() >= next_heartbeat:
            next_heartbeat = time.time() + HEARTBEAT_SECONDS
            send(socket, {'MsgType': MESSAGE_TYPES['HEARTBEAT_REQ']})
        try:
            raw = socket.recv()
        except Exception:
            continue
        recv = time.time_ns()
        try:
            data = json.loads(raw)
        except ValueError:
            counts['NON_JSON'] += 1
            continue
        kind = NAMES.get(data.get('MsgType'), hex(data.get('MsgType', 0)))
        counts[kind] += 1
        code = data.get('ContractCode')
        if not code or kind != 'MARKET_DATA':
            continue
        event = seconds_of_day(data.get('TimeStamp'))
        if event is not None:
            local = (recv / 1e9 + 8 * 3600) % 86400      # UTC+8 wall clock in seconds
            diff = (local - event) * 1000
            if -5_000 < diff < 60_000:
                lag_ms.append(diff)
        latest[code] = data
    return counts, latest, lag_ms


def audit(wanted, latest):
    """Compare every subscribed contract with the newest ActionDay the feed produced."""
    newest = max((int(data['ActionDay']) for data in latest.values()
                  if isinstance(data.get('ActionDay'), int)), default=None)
    never = [code for code in wanted if code not in latest]
    stale = [code for code in wanted if code in latest and newest is not None
             and int(latest[code].get('ActionDay') or 0) < newest]
    missing = [code for code in wanted if code in latest
               and not (latest[code]['BidPriceList'][0] > 0 and latest[code]['AskPriceList'][0] > 0)]
    return {'newestActionDay': newest, 'subscribed': len(wanted), 'pushed': len(latest),
            'neverPushed': never, 'staleActionDay': stale, 'twoSidedMissing': missing}


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--seconds', type=float, default=30, help='how long to listen')
    parser.add_argument('--contract', action='append', default=[],
                        help='contract code to subscribe (repeatable)')
    parser.add_argument('--audit', help='JSON file {"6": [codes...]} to audit instead of --contract')
    parser.add_argument('--write-report', help='write the result as JSON to this path')
    args = parser.parse_args()
    if args.audit:
        plan = json.load(open(args.audit, encoding='utf-8'))
    elif args.contract:
        plan = {'6': args.contract}
    else:
        plan = {'6': ['ag2702', 'ag2702C11000']}
    wanted = [code for codes in plan.values() for code in codes]
    socket, user, password = open_session()
    try:
        login(socket, user, password)
        subscribe(socket, plan)
        counts, latest, lag_ms = sample(socket, args.seconds)
    finally:
        logout(socket)
    print('message types:', dict(counts))
    if lag_ms:
        lag_ms.sort()
        pick = lambda q: round(lag_ms[min(len(lag_ms) - 1, int(len(lag_ms) * q))], 1)
        print(f'host clock minus service TimeStamp, ms: p50={pick(0.5)} p90={pick(0.9)} max={pick(1.0)}')
    by_day = collections.Counter(data.get('ActionDay') for data in latest.values())
    print('last ActionDay per pushed contract:', dict(by_day))
    result = audit(wanted, latest)
    print(f"subscribed={result['subscribed']} pushed_in_window={result['pushed']} "
          f"never_pushed={len(result['neverPushed'])} stale_action_day={len(result['staleActionDay'])} "
          f"missing_two_sided={len(result['twoSidedMissing'])}")
    for label in ('neverPushed', 'staleActionDay', 'twoSidedMissing'):
        if result[label]:
            shown = result[label][:12]
            print(f'  {label}: {shown}{" ..." if len(result[label]) > 12 else ""}')
    if args.write_report:
        with open(args.write_report, 'w', encoding='utf-8') as handle:
            json.dump({'seconds': args.seconds, 'counts': dict(counts),
                       'clockSkewMs': {'samples': len(lag_ms),
                                       'p50': round(lag_ms[len(lag_ms) // 2], 1) if lag_ms else None},
                       'audit': result,
                       'lastActionDayPerContract': {code: data.get('ActionDay')
                                                    for code, data in latest.items()}},
                      handle, ensure_ascii=False, indent=1)
        print('report written to', args.write_report)
    return 0 if not result['neverPushed'] else 1


if __name__ == '__main__':
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        sys.exit(2)
