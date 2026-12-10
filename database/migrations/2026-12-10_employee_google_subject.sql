ALTER TABLE employee ADD COLUMN IF NOT EXISTS google_subject VARCHAR(255);

CREATE UNIQUE INDEX IF NOT EXISTS uk_employee_google_subject ON employee (google_subject);
