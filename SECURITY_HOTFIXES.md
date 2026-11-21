# Security & integrity hotfixes — deployment notes

Branch: `security/hotfixes`. Compatible with the current Angular frontend (same URLs and response
shapes). See `docs/REBUILD_PLAN.md` in the frontend repository for the full audit.

## Before deploying

1. **Set environment variables on the server** (see `.env.example`):
   `SPRING_PROFILES_ACTIVE=prod`, `DB_PASSWORD`, `MAIL_PASSWORD`, `JWT_SECRET`, `AES_KEY`.
   - `JWT_SECRET`: new random value (`openssl rand -base64 48`).
   - `AES_KEY`: **keep the value currently used in production** for now. Rotating it requires the
     re-encryption migration planned in Phase 4.
   - Optional: `RECAPTCHA_SECRET` (the reCAPTCHA *secret* key) to enforce reCAPTCHA on password resets.
2. **Rotate the database and SMTP passwords** — the old values are in the git history.
3. Build with `mvn clean package` (Java 21+). `mvn test` no longer needs MySQL.

## What changes for users

- Everyone signs in again once (new signing key; sessions now carry a token type).
- Customer accounts deactivated by an admin are now really blocked (the toggle had no effect).
- Ten wrong passwords in 15 minutes temporarily lock sign-in for that account (HTTP 429).
- Wrong password and unknown e-mail now give the same answer (HTTP 403).

## What changes for administrators

- Editing a price/duration group only changes codes that are still for sale. Sold codes keep their
  price; a sold code can only receive a corrected value.
- Reservations not confirmed within 84 hours are cancelled and their codes return to sale
  (checked every 10 minutes).
- `/users/balances/add|deduct|update` and balance-history top-ups now change the balance customers
  actually spend, starting from its real current value.

## Removed endpoints (never used by the frontend)

`POST /api/v1/auth/register`, `/auth/login`, `/auth/login_admin`, `/auth/login_mfa`.

## After deploying — data checks

```sql
-- 1. Every administrator account must be legitimate
SELECT id, email, date_creation FROM users WHERE role = 'ADMIN';

-- 2. Codes delivered to more than one customer by the old selection bug
SELECT related_code_id, COUNT(*) AS buyers
FROM subscriptions WHERE state = 'COMPLETED'
GROUP BY related_code_id HAVING COUNT(*) > 1;

-- 3. Spendable balance vs. legacy balance table (drift caused by the old top-up logic)
SELECT u.id, u.email, u.balance AS spendable, ub.balance AS legacy
FROM users u JOIN user_balances ub ON ub.user_id = u.id
WHERE ABS(u.balance - ub.balance) > 0.01;
```

Also review the images folder (`IMAGES_PATH`) for files that are not server logos: uploads were
previously possible without signing in.
