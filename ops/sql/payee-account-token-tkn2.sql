-- PMTHUB (Oracle 19c). Run before deploying the TKN-2 (AES-256-GCM) payee tokenisation.
-- TKN-2 tokens for the longest accepted account number (30 characters) are 83 characters.
ALTER TABLE PAYEE MODIFY (ACCOUNT_TOKEN VARCHAR2(128 CHAR));

-- After starting one instance with BOA_TOKENISATION_MIGRATE_LEGACY=true, this must return 0.
-- SELECT COUNT(*) FROM PAYEE WHERE ACCOUNT_TOKEN NOT LIKE 'v2:%';
