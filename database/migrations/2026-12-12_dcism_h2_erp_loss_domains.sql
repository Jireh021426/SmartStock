-- Preserve native H2 enum validation when ERP tables are installed as VARCHAR.
-- ADD CONSTRAINT checks existing records before activating each domain rule.
ALTER TABLE inventory_loss_request ADD CONSTRAINT IF NOT EXISTS ck_inventory_loss_cause
    CHECK (cause IN ('DAMAGE', 'EXCESS', 'HANDLING', 'MOISTURE', 'OTHER', 'SPOILAGE', 'UNEXPLAINED'));
ALTER TABLE inventory_loss_request ADD CONSTRAINT IF NOT EXISTS ck_inventory_loss_status
    CHECK (status IN ('APPROVED', 'PENDING', 'REJECTED'));
