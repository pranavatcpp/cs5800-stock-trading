-- A session is RUNNING until any service reports session.failed; then it is FAILED and the
-- dashboard shows which service failed and why. The first failure is kept.
ALTER TABLE sessions ADD COLUMN status VARCHAR(16) DEFAULT 'RUNNING' NOT NULL;
ALTER TABLE sessions ADD COLUMN failed_by VARCHAR(64);
ALTER TABLE sessions ADD COLUMN error VARCHAR(1000);
ALTER TABLE sessions ADD COLUMN failed_at TIMESTAMP WITH TIME ZONE;
