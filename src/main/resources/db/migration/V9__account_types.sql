-- Accounts written by an older backend carry the entity's default type name ('User', 'Admin') or none,
-- where the application reads '' (customer) and 'ADMIN' (administrator). Hibernate refuses a row with
-- another value, so every screen loading all accounts failed (users, dashboard, notifications) and
-- those customers could not sign in. The role, which gives the permissions, decides the type.
-- BINARY: the comparison must see case and trailing spaces, as Hibernate does.
UPDATE users
SET dtype = CASE WHEN role = 'ADMIN' THEN 'ADMIN' ELSE '' END
WHERE dtype IS NULL OR BINARY dtype NOT IN (BINARY '', BINARY 'ADMIN');
