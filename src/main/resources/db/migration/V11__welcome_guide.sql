-- The app greets an account with a short step-by-step guide the first time it signs in, then never
-- again: this records when the guide was seen (or skipped). Existing accounts start without a date, so
-- each sees the guide once on its first visit to the new interface. To skip it for them instead, run:
--   UPDATE users SET onboarded_at = NOW(6) WHERE onboarded_at IS NULL;
ALTER TABLE users ADD COLUMN onboarded_at DATETIME(6) NULL;
