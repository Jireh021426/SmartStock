ALTER TABLE employee ADD COLUMN IF NOT EXISTS google_email VARCHAR(254)
    CONSTRAINT ck_employee_google_email_lower CHECK (google_email = LOWER(google_email));
ALTER TABLE employee ADD COLUMN IF NOT EXISTS google_linked_at TIMESTAMP WITH TIME ZONE;

CREATE UNIQUE INDEX IF NOT EXISTS uk_employee_google_email ON employee (google_email);
