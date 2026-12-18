"""Count PostgreSQL commit events, independently of HTTP status and arrival time."""
import collections
import datetime
import json
import math
import re
import statistics
import subprocess
import sys
from pathlib import Path

from strict_fixture import db, HERE, PROJECT, NAMES

HISTORY = """
select split_part(p.idempotency_key,'-',2)::int,p.status,p.public_reference,
    extract(epoch from pg_xact_commit_timestamp(s.xmin))::float8,
    extract(epoch from pg_xact_commit_timestamp(c.xmin))::float8,
    extract(epoch from coalesce(a.occurred_at,c.occurred_at,u.occurred_at))::float8,
    extract(epoch from pg_xact_commit_timestamp(r.xmin))::float8,
    extract(epoch from pg_xact_commit_timestamp(h.xmin))::float8,
    q.biller_code,p.payer_account_id::text,p.quote_id::text
from payments p join payment_quotes q using(quote_id)
left join payment_status_history s on s.payment_id=p.payment_id and s.to_status='SENT_TO_BILLER'
left join payment_status_history c on c.payment_id=p.payment_id and c.to_status='COMPLETED'
left join payment_status_history u on u.payment_id=p.payment_id and u.to_status='UNKNOWN'
left join payment_status_history h on h.payment_id=p.payment_id and h.to_status='FUNDS_HELD'
left join audit_log_entries a on a.correlation_id=(select correlation_id from audit_log_entries
    where object_reference=p.payment_id::text and source_module='PAYMENT' and action='PAYMENT_DISPATCH_CLAIMED')
    and a.action='PAYMENT_PROVIDER_ACCEPTED'
left join biller_callback_receipts r on r.provider_correlation=p.provider_correlation and r.provider_code=q.biller_code
where p.idempotency_key like %s
"""


def stats(seq):
    vals = sorted(seq)
    if not vals:
        return None
    return dict(p50=round(vals[math.ceil(len(vals)*.5)-1], 3),
                p90=round(vals[math.ceil(len(vals)*.9)-1], 3), p95=round(vals[math.ceil(len(vals)*.95)-1], 3),
                p99=round(vals[math.ceil(len(vals)*.99)-1], 3), maximum=round(vals[-1], 3),
                mean=round(statistics.fmean(vals), 3), n=len(vals))


def inside(t, start, end):
    return t is not None and start <= t < end


def report(name):
    folder = Path('target/strict') / name
    meta, rows = [json.loads((folder / f).read_text()) for f in ('meta.json','requests.json')]
    zero = meta['start']
    prefix = name + '-%'
    with db() as con:
        con.execute("begin isolation level repeatable read read only")
        data = con.execute(HISTORY, (prefix,)).fetchall()
        checks = con.execute((HERE / 'strict_checks.sql').read_text(), dict(prefix=prefix)).fetchone()[0]
        notification = con.execute("""select extract(epoch from pg_xact_commit_timestamp(o.xmin))::float8,
            extract(epoch from d.sent_at)::float8 from payment_notification_outcomes o
            join notification_deliveries d using(payment_id) join payments p using(payment_id)
            where idempotency_key like %s""", (prefix,)).fetchall()
        recoveries = con.execute("""select extract(epoch from finished_at)::float8 from status_inquiry_attempts
          join payments using(payment_id) where idempotency_key like %s and finished_at is not null""", (prefix,)).fetchall()
        delivery = {}
        if con.execute("select to_regclass('work_outbox')").fetchone()[0] is not None:
            delivery = con.execute("""select json_build_object(
                'events',count(distinct w.event_id),
                'unacknowledged_db',count(distinct w.event_id) filter (where w.consumed_at is null),
                'confirmed',count(distinct w.event_id) filter (where w.published_at is not null),
                'deliveries',count(*), 'sent', count(*) filter(where d.delivery_state='SENT'),
                'not_ready', count(*) filter(where not d.ready))
                from payments p join notification_deliveries d using(payment_id)
                left join work_outbox w on w.event_id=d.event_id and w.topic='notifications'
                where p.idempotency_key like %s""", (prefix,)).fetchone()[0]
    _, users = json.loads((HERE / '.env.strict-users').read_text())
    _, items, _ = json.loads((HERE / ('.env.quotes-' + name)).read_text())
    events = {}
    checks['request_mismatches'] = abs(len(rows)-len(data))
    by_id = {r[0]:r for r in rows}
    for i, status, ref, sent, completed, observed, callback, held, biller, account, quote in data:
        if i in events or (users[items[i][0]][0],items[i][2],NAMES[items[i][1]]) != (account,quote,biller) \
                or by_id[i][8] != ref or (status == 'COMPLETED' and completed is None):
            checks['request_mismatches'] += 1
        events[i] = [status] + [round(v-zero,6) if v else None for v in (sent,completed,observed,callback,held)]
    print(name, checks)
    anonymous = [row[:8]+events.get(row[0],['ABSENT']+[None]*5) for row in sorted(rows)]
    (folder / 'anonymous.json').write_text(json.dumps(anonymous, separators=(',',':')))
    resources = {}
    for service in ('api','db'):
        readings = [list(map(float,line.split())) for line in (folder / (service+'.txt')).read_text().splitlines()]
        resources[service] = [[b[0]-zero,(b[1]-a[1])/(b[0]-a[0])/10000,b[2]/1048576]
                              for a,b in zip(readings,readings[1:])]
    gc = subprocess.check_output(['docker','exec',PROJECT+'-api-1','sh','-c','cat /tmp/strict-gc.log*']).decode(errors='replace')
    pauses = [(datetime.datetime.fromisoformat(ts).timestamp()-zero,float(ms))
              for ts,ms in re.findall(r'\[(20[^\]]+)\].*?Pause [^\n]*? ([0-9.]+)ms',gc)]
    logs = subprocess.run(['docker','logs','--since',str(int(zero)),PROJECT+'-db-1'],
                          capture_output=True,encoding='utf8',errors='replace').stderr
    waits = [(datetime.datetime.fromisoformat(ts+'+00:00').timestamp()-zero,float(ms))
             for ts,ms in re.findall(r'(20[\d-]+ [\d:.]+) UTC .*?acquired .*? after ([0-9.]+) ms', logs)]
    summary = {'checks':checks, 'delivery':delivery,'windows':{},'status':collections.Counter(r[8] for r in anonymous)}
    begin = 0
    for label,seconds,rate,_ in meta['phases']:
        end = begin + seconds
        cohort = [r for r in anonymous if r[1]==label]
        def within(t):
            return inside(t,begin,end)
        done = [r for r in anonymous if within(r[10])]
        own = [r for r in cohort if within(r[10])]
        samples = [s for s in meta['samples'] if within(s[0]-zero)]
        accepted = [r for r in cohort if r[6] in (200,201,202) and r[7] != 'REJECTED']
        commits = [r[10] for r in cohort if r[10] is not None]
        metrics = dict(offer=rate, seconds=seconds, requests=len(cohort), dropped=seconds*rate-len(cohort),
            submitted=sum(within(r[4]) for r in cohort), accepted_http=sum(within(r[5]) for r in accepted),
            admitted_db=sum(within(r[13]) for r in cohort), completed_cohort=len(own),
            completed_flow=len(done), completed_total=len(commits), failed=sum(r[8] in ('FAILED','REFUNDED') for r in cohort),
            pending=sum(r[8] in ('UNKNOWN','FUNDS_HELD','SENT_TO_BILLER','INITIATED') for r in cohort),
            http_errors=sum(r[6] not in (200,201,202) for r in cohort),
            rejected=sum(r[8]=='REJECTED' for r in cohort),
            pipeline_end=sum(r[13] is not None and r[13]<end and (r[10] is None or r[10]>=end) for r in anonymous),
            drain_s=round(max(0,max(commits, default=end)-end),3),
            http_ms=stats(1000*(r[5]-r[4]) for r in cohort),
            completion_ms=stats(1000*(r[10]-r[4]) for r in cohort if r[10] is not None),
            dispatch_ms=stats(1000*(r[9]-r[4]) for r in cohort if r[9] is not None),
            provider_ms={n:stats(1000*(r[11]-r[9]) for r in cohort if r[2]==i and r[9] and r[11])
                         for i,n in enumerate(NAMES)},
            callbacks=sum(within(r[12]) for r in anonymous),
            recovery=sum(within(t-zero) for t, in recoveries),
            notifications_sent=sum(t is not None and within(t-zero) for _,t in notification),
            notification_queue=sum(t and t-zero<end and (not s or s-zero>=end) or False for t,s in notification),
            gc_pause_ms=stats(ms for t,ms in pauses if within(t)),
            lock_ms_over_10=stats(ms for t,ms in waits if within(t)),
            db_busy=stats(s[2] for s in samples), db_connected=stats(s[1] for s in samples),
            lock_waiters=stats(s[4] for s in samples), max_tx_s=max((s[5] for s in samples),default=None),
            deadlocks_delta=samples[-1][6]-samples[0][6] if samples else None,
            approx_sql_per_offer=round((samples[-1][7]-samples[0][7])/(seconds*rate),2) if samples else None,
            per_second=[sum(inside(r[10],t,t+1) for r in done) for t in range(begin,end)])
        for service,readings in resources.items():
            metrics[service+'_cpu_pct']=stats(cpu for t,cpu,mem in readings if within(t))
            metrics[service+'_mib']=stats(mem for t,cpu,mem in readings if within(t))
        summary['windows'][label]=metrics
        print(label,metrics['submitted'],metrics['accepted_http'],len(own),len(done),len(commits),metrics['http_ms'])
        begin=end
    (folder/'summary.json').write_text(json.dumps(summary,indent=2))


if __name__ == '__main__':
    report(sys.argv[1])
