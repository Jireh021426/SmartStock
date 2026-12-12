# Notifications redesign
Overlay from repository root. Only the template and scoped CSS change. Existing HIGH/MEDIUM/INFORMATION enum values are preserved; labels display Critical/Warning/Information. No backend or database changes. Existing Spring/Thymeleaf POST forms remain intact.

Run Java 21 `mvn clean verify` and preview locally at 390, 768, 1366 and 1920px before pushing. Verify filters, pagination, read and investigation actions using a test database. Static checks only were performed when packaging; no Maven or browser execution.

Rollback: `git restore -- src/main/resources/templates/notifications.html` (only if no other edits to that file), remove the new CSS and this README.
