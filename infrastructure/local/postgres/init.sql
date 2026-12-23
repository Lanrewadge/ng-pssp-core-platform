-- One database and one owner role per service; no service can read another's data.
CREATE ROLE merchant_svc LOGIN PASSWORD 'merchant-local-only';
CREATE ROLE payment_svc LOGIN PASSWORD 'payment-local-only';
CREATE ROLE orchestration_svc LOGIN PASSWORD 'orchestration-local-only';
CREATE ROLE mockbank_svc LOGIN PASSWORD 'mockbank-local-only';

CREATE DATABASE merchant_db OWNER merchant_svc;
CREATE DATABASE payment_db OWNER payment_svc;
CREATE DATABASE orchestration_db OWNER orchestration_svc;
CREATE DATABASE mockbank_db OWNER mockbank_svc;

REVOKE CONNECT ON DATABASE merchant_db, payment_db, orchestration_db, mockbank_db FROM PUBLIC;
GRANT CONNECT ON DATABASE merchant_db TO merchant_svc;
GRANT CONNECT ON DATABASE payment_db TO payment_svc;
GRANT CONNECT ON DATABASE orchestration_db TO orchestration_svc;
GRANT CONNECT ON DATABASE mockbank_db TO mockbank_svc;
