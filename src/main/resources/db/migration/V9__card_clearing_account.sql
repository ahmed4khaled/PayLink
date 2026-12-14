-- Wallet posts provider-confirmed card funding against this system clearing bucket.
INSERT INTO ledger_accounts (ledger_account_id, wallet_id, kind, system_code)
VALUES ('00000000-0000-0000-0000-000000000001', NULL, 'CARD_CLEARING', 'CARD_CLEARING');
