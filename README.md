# SmartStock Phase 4 — Fresh Chicken Business

Java 21+, Maven, Spring Boot 3.3.13, Thymeleaf, H2.

## Run
Open the inner `SmartStock` folder containing `pom.xml`. In that folder run `mvn spring-boot:run`. Open http://localhost:8080/dashboard.

Phase 4 uses its own H2 file at `data/smartstock-chicken-phase4.mv.db`; Phase 3 data is NOT automatically migrated. Do not delete the Phase 3 database.

## Modules
Products: price/kg, cost/kg, stock kg; stock movements; cash/GCash/credit sales; customers/utang repayments; printable receipts; dashboard with date filtering, cost-of-goods snapshots, expense entry, collection breakdown and estimated stock loss.

## Reporting limitations
Gross profit = sales - cost at sale. Estimated result = gross profit - expenses - estimated non-sale stock-out cost. Non-sale stock-out costs use CURRENT product cost, not historical batch purchase cost. Stock-in purchase invoices, payment verification, expense payment methods, cash drawer counts, taxes, payroll accruals, multi-user roles, and true reconciliation are not implemented. Existing Phase 3 sales are not imported. Changing purchase cost only affects future sales. Use test data only.

## Admin Account
Username: admin

## Cashier Account
Username: cashier.demo


## Google Sign-In

### Configure Google Cloud

1. In Google Cloud Console, select a project owned by your organization for SmartStock. Open **Google Auth Platform → Branding** and set the app name and support contact. In **Audience**, choose Internal for a Workspace-only deployment or External for other Google accounts. In External testing mode, add the intended Google accounts as test users. The app requests `openid` and `email`.
2. In **Google Auth Platform → Clients**, create an OAuth client of type **Web application** dedicated to SmartStock. Add the applicable value under **Authorized redirect URIs**. The callback must match exactly, including any context path.

   | Environment | Authorized redirect URI |
   | --- | --- |
   | Local default port | `http://localhost:8080/login/oauth2/code/google` |
   | Production | `https://YOUR-PUBLIC-SMARTSTOCK-HOST/login/oauth2/code/google` |

   Replace the production host with the actual public host. The server-side flow needs no Authorized JavaScript origin. If production terminates TLS at a reverse proxy, forward the public HTTPS scheme and host from the trusted proxy. The cloud profile already enables Spring's forwarded-header handling.
3. Set `SMARTSTOCK_GOOGLE_CLIENT_ID` and `SMARTSTOCK_GOOGLE_CLIENT_SECRET` in the SmartStock process environment and restart the application. Store the secret in your deployment's secret manager or inject it into the local process environment. Keep it out of source files, shell history, and logs. Leave both variables unset for password-only operation.

See [Google's OpenID Connect setup](https://developers.google.com/identity/openid-connect/openid-connect).

### Apply the migration and approve accounts

Before starting the new build against PostgreSQL, apply [the employee Google subject migration](database/migrations/2026-12-10_employee_google_subject.sql) through the normal deployment migration process. The cloud profile validates the schema. The local H2 profile adds the nullable column and uniqueness rule at startup via Hibernate, or you can run the same SQL against H2 through your usual migration process before startup. Existing employees start unlinked.

A SmartStock administrator must verify the employee's identity and ownership of the Google account before authorizing the link. Obtain the case-sensitive `sub` from a Google ID token verified with trusted organizational identity tooling. Verify the signature, issuer, audience, expiry, and verified email. Use the subject from that authenticated identity and confirm the target employee ID in the Employees list or database. A database operator can then run the following parameterized statement, binding the approved subject and employee ID in that order. Confirm exactly one row was updated.

```sql
UPDATE employee
SET google_subject = ?
WHERE id = ? AND active = TRUE AND google_subject IS NULL;
```

A Google subject can belong to only one employee. To revoke Google access, set that employee's `google_subject` to `NULL`. The employee's Google-authenticated session will expire on its next request. The employee's password, role, and assignment are retained. The emergency environment-based admin login has no employee record to link.

Once configured, open `/login` and complete Google sign-in for an approved account. Confirm its role-based landing page and sign out, then repeat with an unapproved account to confirm the rejection message.
