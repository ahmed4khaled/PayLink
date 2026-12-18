"""Open arrivals. Persist anonymous raw observations for separate, repeatable analysis."""
import concurrent.futures
import json
import re
import subprocess
import sys
import threading
import time
from collections import Counter
from pathlib import Path

from strict_fixture import HERE, USERS, PROJECT, check_stack, db, plan, post

now = time.perf_counter


def sync(con):
    probes = []
    for _ in range(15):
        t = now()
        ts = con.execute('select extract(epoch from clock_timestamp())::float8').fetchone()[0]
        end = now()
        probes.append([end - t, ts - (t + end) / 2])
    return min(probes)


def profile(stop, samples):
    with db() as con:
        while not stop.is_set():
            samples.append(con.execute("""
                select extract(epoch from clock_timestamp())::float8,
                  count(*),count(*) filter(where state <> 'idle'),
                  count(*) filter(where wait_event_type='Lock'),
                  (select count(*) from pg_locks where not granted),
                  coalesce(max(extract(epoch from clock_timestamp()-xact_start))::float8,0),
                  (select deadlocks from pg_stat_database where datname=current_database()),
                  (select sum(calls)::bigint from pg_stat_statements where userid=(select oid from pg_roles
                   where rolname=current_user) and query !~* 'pg_stat|pg_locks|clock_timestamp|^show|^begin|^commit|^rollback')
                from pg_stat_activity where datname=current_database() and application_name <> 'strict_meter'
            """).fetchone())
            stop.wait(.35)


def resource(service, duration, out):
    cmd = """i=0; while [ "$i" -lt "$1" ]; do
      i=$((i+1))
      read _ cpu < /sys/fs/cgroup/cpu.stat
      read mem < /sys/fs/cgroup/memory.current
      echo "$(date +%s.%N) $cpu $mem"
      sleep 1
    done"""
    with (out / (service + '.txt')).open('w') as f:
        subprocess.run(['docker', 'exec', PROJECT + '-' + service + '-1', 'sh', '-c', cmd, 'sample', str(duration)], stdout=f, check=False)


def run(name):
    check_stack()
    if not re.fullmatch('[a-z0-9]+', name):
        raise ValueError(name)
    mode, items, retries = json.loads((HERE / ('.env.quotes-' + name)).read_text())
    _, users = json.loads(USERS.read_text())
    out = Path('target/strict') / name
    out.mkdir(parents=True, exist_ok=False)
    phases = plan(mode)
    duration = sum(p[1] for p in phases)
    con = db()
    if con.execute('select count(*) from payments where idempotency_key like %s', (name + '-%',)).fetchone()[0]:
        raise RuntimeError('Choose a unique cohort')
    if con.execute('select min(expires_at) < now() + make_interval(secs => %s) from payment_quotes '
                   'where quote_id=any(%s::uuid[])', (duration + 10, [r[2] for r in items])).fetchone()[0]:
        raise RuntimeError('Expired quote risk')
    size = con.execute("select pg_database_size(current_database()),version(),current_setting('synchronous_commit'),"
                       "current_setting('fsync'),current_setting('track_commit_timestamp')").fetchone()
    print(size, flush=True)
    stop, samples = threading.Event(), []
    sampler = threading.Thread(target=profile, args=(stop, samples))
    pool = concurrent.futures.ThreadPoolExecutor(320)
    for service in ('api', 'db'):
        threading.Thread(target=resource, args=(service, duration + 10, out), daemon=True).start()
    rows = []
    futures = []
    clock = sync(con)
    con.execute('select pg_stat_statements_reset()')
    sampler.start()
    origin = now() + 3

    def send(i, label, due):
        user, provider, quote = items[i]
        body = {'quoteId': quote, 'idempotencyKey': name + '-' + str(i)}
        start = now() - origin
        status, response = post('payments', body, users[user][1])
        rows.append([i, label, provider, round(due, 6), round(start, 6), round(now() - origin, 6),
                     status, response.get('state'), response.get('reference')])

    pos, elapsed = 0, 0
    try:
        for label, seconds, rate, _ in phases:
            for j in range(seconds * rate):
                due = elapsed + j / rate
                remaining = origin + due - now()
                if remaining > 0:
                    time.sleep(remaining)
                futures.append(pool.submit(send, pos, label, due))
                pos += 1
            elapsed += seconds
            print(label, pos, len(rows), Counter(row[6] for row in rows), flush=True)
            if pos - len(rows) > 450 or sum(r[6] >= 500 or not r[6] for r in rows) > max(5, pos * .01):
                print('unstable, remaining iterations dropped')
                break
        for future in futures:
            future.result()
    finally:
        stop.set()
        sampler.join()
        pool.shutdown()
        meta = dict(name=name, phases=phases, size=size, retries=retries, start=origin + clock[1],
                    clock=clock, end_clock=sync(con), samples=samples)
        (out / 'meta.json').write_text(json.dumps(meta))
        (out / 'requests.json').write_text(json.dumps(rows))
    queries = con.execute("""select regexp_replace(left(query,170),'\\s+',' ','g'),calls,
        round(total_exec_time::numeric,2)::float8,round(max_exec_time::numeric,2)::float8
        from pg_stat_statements where query !~* 'pg_stat|pg_locks|clock_timestamp'
        order by total_exec_time desc limit 25""").fetchall()
    (out / 'sql.json').write_text(json.dumps(queries, indent=1))
    print('HTTP done', len(rows), 'clock', clock[0], 'drift', meta['end_clock'][1]-clock[1], flush=True)
    while now() < origin + duration + 210:
        states = dict(con.execute('select status,count(*) from payments where idempotency_key like %s group by status',
                                  (name + '-%',)).fetchall())
        print(round(now() - origin), states, flush=True)
        if not any(states.get(s) for s in ('SENT_TO_BILLER', 'UNKNOWN', 'FUNDS_HELD', 'INITIATED')):
            break
        time.sleep(5)
    con.close()


if __name__ == '__main__':
    run(sys.argv[1])
