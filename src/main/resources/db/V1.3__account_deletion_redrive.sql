-- Periodic re-drive of AccountDeleted events: identity stays the source of truth for completed
-- deletions and re-publishes the event for a bounded retention window so other services can
-- erase any rows written in flight after the first erasure pass.
ALTER TABLE account_deletion_requests
    ADD COLUMN last_redrive_at TIMESTAMPTZ,
    ADD COLUMN redrive_count INTEGER NOT NULL DEFAULT 0;

CREATE INDEX idx_account_deletion_redrive
    ON account_deletion_requests(status, completed_at, last_redrive_at);
