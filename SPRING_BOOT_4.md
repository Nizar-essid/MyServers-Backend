# Spring Boot 4 — deployment notes

The backend moved from Spring Boot 3.3.1 (open-source support ended in mid-2025) to **Spring Boot 4.2.0**
(Spring Framework 7.1, Spring Security 7.2, Hibernate 7.4, Flyway 12, Jackson 3, embedded Tomcat 11).

## What to check before deploying

1. **Java 21 or later** on the server (unchanged).
2. **How the WAR is run.** Production sets `server.port=7070`, so it is expected to run with its own embedded
   server: `java -jar ipServers-0.0.1-SNAPSHOT.war`. That needs nothing else. If the WAR is instead dropped into
   a separately installed Tomcat, that Tomcat must be **version 11** (Servlet 6.1); Tomcat 10 will not start it.
3. **Database version.** Hibernate 7 and Flyway 12 officially support MySQL 8.0+ and MariaDB 10.6+.
   The tests and a production-profile start-up were run against MariaDB 10.4 (the XAMPP version) and
   passed; on such an old server Hibernate only logs warning `HHH000511` at start-up. Upgrading the
   database server is recommended, not required.
4. Environment variables are unchanged (see `.env.example`).

## Behaviour kept on purpose

- JSON: `spring.jackson.use-jackson2-defaults=true` keeps the exact JSON the legacy app sends and receives
  (date formats, nulls, unknown fields). Amounts are still written as plain numbers
  (`spring.jackson.write.write-bigdecimal-as-plain`; the old `spring.jackson.generator.*` key is no longer read).
- Error responses still never include exception messages or stack traces
  (`spring.web.error.include-*`, renamed from `server.error.include-*`).
- Flyway still applies the migrations at start-up: Boot 4 needs `spring-boot-starter-flyway` for that
  (`flyway-core` alone would silently skip them).

## Changed at the same time

- `/actuator/health` no longer logs in to the mail server (`management.health.mail.enabled=false`). The
  endpoint is public: every call used to open an SMTP session to the OVH mailbox, and an OVH outage marked
  the whole API as down.
- Sign-in answers take the same time whether the e-mail has an account or not (the password is always
  checked, against a dummy hash for unknown e-mails), on both the v2 and the legacy sign-in endpoints.
- Unused libraries removed: `com.auth0:java-jwt`, `spring-session-core`. jjwt updated to 0.13.0.
