# SmartStock upgrade — phase 1, untested candidate

Includes atomic multi-product blind count submission (individual review retained) and manager/admin operational review queue. Existing financial KPI section already includes gross profit, COGS and expenses. No schema changes. No supplier payable, FIFO, closing lock, bank deposit, PWA or backup automation implementation in this package.

Test locally with Java 21 and `mvn clean verify` before deploying. Test auditor submission with two products, duplicate product rejection, rollback if one product has a pending audit, manager approval/rejection, role access and dashboard counts. Use a test database. Back up production before deploying. Commit only after review; revert the upgrade commit to roll back code. No data migration needed; submitted audits remain historical records.
