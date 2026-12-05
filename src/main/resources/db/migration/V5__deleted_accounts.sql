-- Deleting an account used to only disable it (state = 0), exactly like the disable button, and the
-- users screen then hid it for good. Deleted accounts are now marked, kept for the history (purchases,
-- ledger) and refused at sign-in whatever their role; disabled ones stay listed and can be enabled again.
ALTER TABLE users ADD COLUMN deleted_at DATETIME(6) NULL;
