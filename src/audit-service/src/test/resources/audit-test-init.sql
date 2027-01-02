CREATE ROLE audit_service LOGIN PASSWORD 'audit_service_test';
GRANT CONNECT ON DATABASE urbanaudit TO audit_service;
GRANT USAGE ON SCHEMA public TO audit_service;
