-- Run after the financial drain. Normal customer workload only. No mutations.
WITH pay AS MATERIALIZED (
    SELECT p.*, q.total,q.principal,q.fee,q.biller_code
    FROM payments p JOIN payment_quotes q USING(quote_id) WHERE p.idempotency_key LIKE %(prefix)s
), movements AS (
    SELECT m.payment_id, m.kind, m.wallet_id, m.movement_id, m.finalized, count(l.line_no) lines,
        sum(l.signed_amount) net, bool_or(a.wallet_id IS NOT NULL AND a.wallet_id<>m.wallet_id) wrong_owner,
        sum(l.signed_amount) FILTER (WHERE a.kind='AVAILABLE') available,
        sum(l.signed_amount) FILTER (WHERE a.kind='HELD') held,
        sum(l.signed_amount) FILTER (WHERE a.kind='FEE_INCOME') fees,
        sum(l.signed_amount) FILTER (WHERE a.kind='BILLER_PAYABLE') payable
    FROM financial_movements m LEFT JOIN ledger_entries l USING(movement_id)
    LEFT JOIN ledger_accounts a USING(ledger_account_id)
    GROUP BY m.movement_id
), effects AS (
    SELECT p.payment_id, p.status,
        count(*) FILTER (WHERE m.kind='HOLD' AND available=-p.total AND held=p.total AND lines=3) holds,
        count(*) FILTER (WHERE m.kind='CAPTURE' AND held=-p.total AND fees=p.fee AND payable=p.principal
                         AND lines=3) captures,
        count(*) FILTER (WHERE m.kind='RELEASE' AND held=-p.total AND available=p.total) releases,
        count(m.kind) movements, bool_or(wrong_owner OR m.wallet_id<>p.payer_wallet_id) wrong
    FROM pay p LEFT JOIN movements m USING(payment_id) GROUP BY p.payment_id,p.status
), balances AS (
    SELECT a.wallet_id,a.kind,sum(l.signed_amount) actual
    FROM ledger_accounts a JOIN ledger_entries l USING(ledger_account_id)
    WHERE a.wallet_id IS NOT NULL GROUP BY 1,2
), dues AS (
    SELECT p.payer_wallet_id wallet_id, sum(q.total) FILTER (WHERE p.status NOT IN ('REJECTED','REFUNDED')) debited,
        sum(q.total) FILTER (WHERE p.status IN ('SENT_TO_BILLER','UNKNOWN','FUNDS_HELD','FAILED')) pending
    FROM payments p JOIN payment_quotes q USING(quote_id) GROUP BY 1
), customer_history AS (
    SELECT sum(l.signed_amount) over(partition by l.ledger_account_id order by pg_xact_commit_timestamp(l.xmin),l.movement_id,l.line_no) balance
    FROM ledger_entries l JOIN ledger_accounts a USING(ledger_account_id) WHERE a.kind='AVAILABLE'
), receipts AS (
    SELECT p.payment_id, count(d.notification_id) n, count(distinct d.channel) channels,
        bool_and(d.recipient_account_id=p.payer_account_id AND d.confirmed_total=p.total
            AND d.outcome='SUCCESS' AND d.payment_reference=p.public_reference AND d.channel IN ('PUSH','SMS')) valid
    FROM pay p LEFT JOIN notification_deliveries d USING(payment_id)
    WHERE p.status='COMPLETED' GROUP BY p.payment_id
)
SELECT json_build_object(
  'payments',(SELECT count(*) FROM pay),
  'duplicate_quotes',(SELECT count(*)-count(distinct quote_id) FROM pay),
  'duplicate_keys',(SELECT count(*)-count(distinct idempotency_key) FROM pay),
  'wrong_financial_effects',(SELECT count(*) FROM effects WHERE wrong OR
    holds<>(status<>'REJECTED')::int OR captures<>(status='COMPLETED')::int OR
    releases<>(status='REFUNDED')::int OR movements<>holds+captures+releases),
  'unbalanced_or_unfinalized_all',(SELECT count(*) FROM movements WHERE NOT finalized OR lines<2 OR net<>0),
  'missing_movement_audits_all',(SELECT count(*) FROM movements m WHERE NOT EXISTS (
      SELECT 1 FROM audit_log_entries a WHERE a.movement_id=m.movement_id AND a.actor_type IS NOT NULL
      AND a.occurred_at IS NOT NULL AND a.reason_code<>'')),
  'missing_or_unauthorized_admission',(SELECT count(*) FROM pay p WHERE NOT EXISTS (
      SELECT 1 FROM audit_log_entries a WHERE a.object_reference=p.payment_id::text AND a.source_module='PAYMENT'
      AND a.action='PAYMENT_ADMISSION' AND a.actor_account_id=p.payer_account_id)),
  'missing_completion_audits',(SELECT count(*) FROM pay p WHERE p.status='COMPLETED' AND NOT EXISTS (
      SELECT 1 FROM audit_log_entries a WHERE a.object_reference=p.payment_id::text AND a.source_module='PAYMENT'
      AND a.action='PAYMENT_COMPLETED')),
  'unexpected_commissions_all',(SELECT count(*) FROM commission_awards),
  'unexpected_admin_actions_all',(SELECT count(*) FROM audit_log_entries WHERE actor_type='AUTHENTICATED'
      AND action LIKE 'ADMIN%%'),
  'negative_available_all',(SELECT count(*) FROM customer_history WHERE balance<0),
  'incorrect_wallet_buckets_all',(SELECT count(*) FROM balances b LEFT JOIN dues d USING(wallet_id)
      WHERE actual <> CASE kind WHEN 'AVAILABLE' THEN 4800-coalesce(debited,0) ELSE coalesce(pending,0) END),
  'bad_notification_intents',(SELECT count(*) FROM receipts WHERE n<>2 OR channels<>2 OR NOT valid),
  'wrong_provider_identity',(SELECT count(*) FROM pay WHERE provider_correlation IS DISTINCT FROM public_reference),
  'missing_or_mismatched_callbacks',(SELECT count(*) FROM pay p WHERE biller_code='TopUpNet' AND NOT EXISTS (
      SELECT 1 FROM biller_callback_receipts r JOIN payment_status_history h ON h.payment_id=p.payment_id
      AND h.to_status='COMPLETED' AND h.evidence_ref=r.evidence_reference
      WHERE r.provider_correlation=p.provider_correlation AND r.provider_code=p.biller_code)),
  'unresolved',(SELECT count(*) FROM pay WHERE status<>'COMPLETED'),
  'wrong_history',(SELECT count(*) FROM pay p WHERE p.status IS DISTINCT FROM
      (SELECT to_status FROM payment_status_history h WHERE h.payment_id=p.payment_id ORDER BY sequence_no DESC LIMIT 1)),
  'missing_attempt',(SELECT count(*) FROM pay p WHERE NOT EXISTS (
      SELECT 1 FROM payment_attempts t WHERE t.payment_id=p.payment_id AND t.payer_account_id=p.payer_account_id))
)
