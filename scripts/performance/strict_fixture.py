"""Disposable, loopback-only fixtures. The local session cache must never leave this directory."""
import collections
import concurrent.futures as futures
import http.client
import json
import secrets
import subprocess
import sys
import threading
import time
from decimal import Decimal
from pathlib import Path

import psycopg

import e17_payment_load as e17

HERE = Path(__file__).resolve().parent
USERS = HERE / '.env.strict-users'
PROJECT = 'paylink-strict-27432'
LOCAL = threading.local()
CUSTOMERS = 2048
NAMES = e17.PROVIDERS


def db():
    password = (HERE / '.env.strict').read_text().splitlines()[0].split('=', 1)[1]
    return psycopg.connect(host='127.0.0.1', port=27432, dbname='strict_perf', user='strict_perf',
                           password=password, autocommit=True, application_name='strict_meter')


def check_stack():
    for service, port in [('api', '8080'), ('db', '5432')]:
        address = subprocess.check_output(['docker', 'port', PROJECT + '-' + service + '-1', port], text=True)
        if address.strip() != '127.0.0.1:' + ('27880' if service == 'api' else '27432'):
            raise RuntimeError('Expected private fixture stack only')


def post(route, data, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if not getattr(LOCAL, 'conn', None):
        LOCAL.conn = http.client.HTTPConnection('127.0.0.1', 27880, timeout=30)
    try:
        LOCAL.conn.request('POST', '/api/v1/' + route, json.dumps(data), headers)
        resp = LOCAL.conn.getresponse()
        raw = resp.read()
        return resp.status, json.loads(raw) if raw else {}
    except (OSError, http.client.HTTPException, ValueError):
        LOCAL.conn.close()
        LOCAL.conn = None
        return 0, {}


def register(i):
    user = {'phoneNumber': f'010{start + i:08d}', 'password': secrets.token_urlsafe(24)}
    code, row = post('accounts', dict(user, fullName=f'Strict {i}'))
    if code != 201:
        raise RuntimeError(f'register failed {code}')
    code, session = post('auth/login', user)
    if code != 200:
        raise RuntimeError(f'login failed {code}')
    return row['accountId'], session['accessToken']


def seed():
    with db() as con:
        if USERS.exists() or con.execute('select count(*) from accounts').fetchone()[0]:
            raise RuntimeError('Fresh disposable database required')
        con.execute('create extension if not exists pg_stat_statements')
        if con.execute('show track_commit_timestamp').fetchone()[0] != 'on':
            raise RuntimeError('Missing commit clock')
        def run_sql(project, database, username, sql):
            with db() as fixture:
                cur = fixture.execute(sql)
                return '\n'.join('|'.join(map(str, row)) for row in cur) if cur.description else ''
        e17.compose_sql = run_sql
        e17.FUNDING_AMOUNT = Decimal('4800.00')
        tag = secrets.token_hex(4)
        services = e17.seed_catalog(PROJECT, '', '', tag)
        con.execute("""update fee_rules set kind='PERCENTAGE', fixed_fee=null, percentage_rate=0.015,
                    minimum_fee=1.00 where service_id=%s""", (services[NAMES[2]],))
        users = []
        with futures.ThreadPoolExecutor(12) as pool:
            for row in pool.map(register, range(CUSTOMERS)):
                users.append(row)
                if len(users) % 256 == 0:
                    print('authenticated', len(users), flush=True)
        e17.seed_funding(PROJECT, '', '', tag, [row[0] for row in users])
        USERS.write_text(json.dumps([services, users]), encoding='utf8')


def plan(mode):
    # (label, duration, rate, provider index or -1 for deterministic round robin)
    if mode == 'scan':
        return [('prime', 4, 12, -1)] + [(p, 8, 40, i) for i, p in enumerate(NAMES)] + [
            ('step' + str(rate), 12, rate, -1) for rate in (10, 25, 50, 75, 100, 125, 150)]
    if mode == 'sustain':
        return [('fill', 125, 100, -1)] + [('minute' + str(n), 60, 100, -1) for n in range(1, 6)]
    if mode == 'headroom':
        return [('fill', 125, 110, -1)] + [('capacity' + str(n), 60, 110, -1) for n in range(1, 4)]
    if mode == 'margin':
        return [('fill', 125, 110, -1), ('capacity', 60, 110, -1)]
    if mode == 'repeat':
        return [('fill', 125, 100, -1), ('target', 60, 100, -1)]
    raise ValueError(mode)


def prepare(mode, name, offset):
    if not name.isalnum() or not name.isascii() or not name.islower():
        raise ValueError(name)
    services, users = json.loads(USERS.read_text())
    items = []
    for phase, seconds, rate, provider in plan(mode):
        for i in range(seconds * rate):
            idx = (len(items) + offset) % len(users)
            items.append([idx, provider if provider != -1 else i % 3, None])
    retries = collections.Counter()

    def quote(i):
        idx, provider, _ = items[i]
        for attempt in range(5):
            status, response = post('payments/inquiries', {
                'serviceId': services[NAMES[provider]], 'subscriberFields': {'meterNumber': f'{name}-{i}'}},
                users[idx][1])
            if status in (200, 201) and response.get('quoteId'):
                items[i][2] = response['quoteId']
                return
            retries[status] += 1
            if status not in (0, 502, 503, 504):
                break
            time.sleep(.2 * (attempt + 1))
        raise RuntimeError(f'quote {i} failed {status}')

    with futures.ThreadPoolExecutor(144) as pool:
        for i, _ in enumerate(pool.map(quote, range(len(items)))):
            if i % 2000 == 0:
                print('quoted', i, len(items), retries, flush=True)
    (HERE / ('.env.quotes-' + name)).write_text(json.dumps([mode, items, retries]))
    print('ready', name, len(items), retries, flush=True)


if __name__ == '__main__':
    check_stack()
    start = secrets.randbelow(90_000_000)
    if sys.argv[1] == 'seed':
        seed()
    else:
        prepare(sys.argv[1], sys.argv[2], int(sys.argv[3]))
