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
   | Local Google linking | `http://localhost:8080/google-link/oauth2/code/google` |
   | Production | `https://YOUR-PUBLIC-SMARTSTOCK-HOST/login/oauth2/code/google` |
   | Production Google linking | `https://YOUR-PUBLIC-SMARTSTOCK-HOST/google-link/oauth2/code/google` |

   Replace the production host with the actual public host. The server-side flow needs no Authorized JavaScript origin. If production terminates TLS at a reverse proxy, forward the public HTTPS scheme and host from the trusted proxy. The cloud profile already enables Spring's forwarded-header handling.
3. Set `SMARTSTOCK_GOOGLE_CLIENT_ID` and `SMARTSTOCK_GOOGLE_CLIENT_SECRET` in the SmartStock process environment and restart the application. Store the secret in your deployment's secret manager or inject it into the local process environment. Keep it out of source files, shell history, and logs. Leave both variables unset for password-only operation.

See [Google's OpenID Connect setup](https://developers.google.com/identity/openid-connect/openid-connect).

### Apply the migration and approve accounts

Before starting the new build against PostgreSQL, apply [the employee Google subject migration](database/migrations/2026-12-10_employee_google_subject.sql) if needed, followed by [the Google linking migration](database/migrations/2026-12-11_employee_google_link.sql). The cloud profile validates the schema. The local H2 profile manages the schema via Hibernate. Existing links are retained.

For the DCISM file-backed H2 installation, confirm the effective launcher uses `ddl-auto=update` if Hibernate will perform the upgrade. With the existing schema, Hibernate adds the linking columns and audit table at startup. A launcher using `validate` or `none` needs the SQL migrations applied to the closed, backed-up H2 database before the candidate starts. The deployment worker backs up and restores the JAR and H2 file as a pair. If the candidate accepted traffic before a rollback, retain its database and reconcile writes, including Google revocations, before reopening access. [DCISM deployment and recovery procedures](tools/deployment/README.md#backup-and-recovery)

For a proxied DCISM installation, verify both callback URIs against the public HTTPS origin in Google Cloud and the deployed authorization redirects. The H2 profile leaves forwarded-header processing to the launcher. If the launcher uses `SERVER_FORWARD_HEADERS_STRATEGY=framework`, the trusted proxy must strip client-supplied forwarding headers and set the public scheme and host itself. Keep OAuth request payload and header tracing disabled, and configure proxy access logs to omit query strings on both callback routes.

1. As a SmartStock administrator, open **Employees** and select **Invite to link** for the intended active employee. Share the displayed code privately with that employee. The code expires after 30 minutes. **Replace invite** and **Cancel invite** invalidate the previous code.
2. The employee signs in with their SmartStock username and password, opens `/google-link`, enters the code, and chooses the Google account to link. SmartStock validates Google's ID token and saves the verified subject when the invitation is redeemed. A Google subject can belong to only one employee.
3. The employee can now use **Sign in with Google** from `/login` with their existing SmartStock role and assignment.

Use **Unlink Google** in Employees to revoke Google access. Existing Google sessions expire on their next request, even if the same account has already been linked again. Password sessions can continue. The environment-based emergency admin can issue invitations but has no employee record to link.

The `employee_google_link_event` audit table records invitation issuance and cancellation, successful linking, and unlinking. A successful link records the employee and authorizing administrator. The audit stores neither invitation codes nor Google identity claims.
