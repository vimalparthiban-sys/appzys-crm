-- =========================================================================
-- APPZYS CRM - Phase 3 Additive Migration: Per-Employee AI Tokens & Audit Attribution
-- Target: TiDB Cloud Serverless v8.5.3 (Database: appzys_crm)
-- NOTE: Additive only. Does NOT modify, delete, or truncate existing records.
-- =========================================================================

USE appzys_crm;

-- 1. Database-Backed Per-Employee AI Credentials (SHA-256 hashed, revocable)
CREATE TABLE IF NOT EXISTS crm_ai_tokens (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    token_id VARCHAR(64) NOT NULL UNIQUE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    member_id VARCHAR(32) NOT NULL,
    client_type VARCHAR(32) NOT NULL,
    label VARCHAR(100) NOT NULL,
    scopes VARCHAR(255) NOT NULL DEFAULT 'READ,WRITE_LEADS,WRITE_CONTACTS,WRITE_FOLLOWUPS,WRITE_ACTIVITIES',
    is_revoked BOOLEAN NOT NULL DEFAULT FALSE,
    expires_at TIMESTAMP NULL,
    last_used_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMP NULL,
    INDEX idx_ai_token_member (member_id, is_revoked)
);

-- 2. Extend AI Audit Logs with Employee Attribution, Token ID, Client Type, and Outcome
ALTER TABLE crm_ai_audit_logs ADD COLUMN IF NOT EXISTS member_id VARCHAR(32) NULL;
ALTER TABLE crm_ai_audit_logs ADD COLUMN IF NOT EXISTS member_name VARCHAR(64) NULL;
ALTER TABLE crm_ai_audit_logs ADD COLUMN IF NOT EXISTS client_type VARCHAR(32) NULL;
ALTER TABLE crm_ai_audit_logs ADD COLUMN IF NOT EXISTS token_id VARCHAR(64) NULL;
ALTER TABLE crm_ai_audit_logs ADD COLUMN IF NOT EXISTS outcome VARCHAR(32) NOT NULL DEFAULT 'SUCCESS';
CREATE INDEX IF NOT EXISTS idx_ai_audit_member ON crm_ai_audit_logs (member_id, created_at);
