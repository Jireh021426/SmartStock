-- Synthetic Phase 1 rows used only in an isolated migration rehearsal.
INSERT INTO supplier (id, code, name, active, created_at)
VALUES (101, 'ERP-REHEARSAL', 'Fixture Supplier', TRUE, TIMESTAMP '2026-11-01 07:00:00');

INSERT INTO stock_location (id, code, name, location_type, active)
VALUES (101, 'ERP-FIXTURE', 'Fixture Stall', 'STALL', TRUE);

INSERT INTO employee (id, username, full_name, password_hash, role, location_id, active, created_at)
VALUES (101, 'fixture-cashier', 'Fixture Cashier', 'unusable-fixture-hash', 'CASHIER', 101, TRUE,
        TIMESTAMP '2026-11-01 07:00:00'),
       (102, 'fixture-manager', 'Fixture Manager', 'unusable-fixture-hash', 'MANAGER', NULL, TRUE,
        TIMESTAMP '2026-11-01 07:00:00'),
       (103, 'fixture-sender', 'Fixture Sender', 'unusable-fixture-hash', 'SENDER', 101, TRUE,
        TIMESTAMP '2026-11-01 07:00:00');

INSERT INTO product (id, product_type, sku, name, cost_per_kg, price, stock_kg, low_stock_kg)
VALUES (101, 'WHOLE', 'ERP-FIXTURE-101', 'Fixture Stock', 102.35, 181.25, 17.125, 2.000);

INSERT INTO location_inventory (id, location_id, product_id, stock_kg)
VALUES (101, 101, 101, 17.125);

INSERT INTO customer (id, name, phone, balance, customer_type)
VALUES (101, 'Fixture Retail Account', 'ERP-TEST-RETAIL', 156.32, 'RETAIL'),
       (102, 'Fixture Independent Account', 'ERP-TEST-INDEPENDENT', 0.00, 'INDEPENDENT_STALL');

INSERT INTO stock_movement
    (id, product_id, location_id, supplier_id, supplier_code_at_delivery, supplier_name_at_delivery,
     delivery_receipt_number, reason, movement_category, type, weight_kg, purchase_cost_per_kg,
     total_purchase_cost, average_cost_after, business_date, recorded_at)
VALUES (101, 101, 101, 101, 'ERP-REHEARSAL', 'Fixture Supplier', 'ERP-DELIVERY-101', 'Synthetic receipt',
        'PURCHASE', 'STOCK_IN', 20.875, 100.25, 2092.72, 102.35, DATE '2026-11-04', TIMESTAMP '2026-11-04 07:15:00');

INSERT INTO sale
    (id, product_id, location_id, cashier_id, customer_id, product_name, price_per_kg, weight_kg,
     total, cost_at_sale, gross_profit, payment_method, sold_at, business_date)
VALUES (101, 101, 101, 101, 101, 'Fixture Stock', 181.25, 3.750, 679.69, 384.18, 295.51, 'CREDIT',
        TIMESTAMP '2026-11-04 09:30:00', DATE '2026-11-04');

INSERT INTO credit_payment (id, customer_id, cashier_id, amount, method, paid_at, business_date)
VALUES (101, 101, 101, 523.37, 'CASH', TIMESTAMP '2026-11-04 14:00:00', DATE '2026-11-04');

INSERT INTO cashier_remittance
    (id, cashier_id, location_id, business_date, expected_cash, expected_gcash,
     declared_cash, declared_gcash, cash_variance, gcash_variance, confirmed_cash, confirmed_gcash,
     submitted_at, verified_at, verified_by_id, status)
VALUES (101, 101, 101, DATE '2026-11-04', 523.37, 0.00, 523.37, 0.00, 0.00, 0.00, 523.37, 0.00,
        TIMESTAMP '2026-11-04 18:15:00', TIMESTAMP '2026-11-04 18:30:00', 102, 'VERIFIED');

INSERT INTO expense (id, category, description, amount, incurred_at)
VALUES (101, 'Handling', 'Synthetic handling expense', 47.35, TIMESTAMP '2026-11-04 12:00:00');

INSERT INTO independent_delivery_dispatch
    (id, customer_id, product_id, location_id, sender_id, request_id, price_per_kg, weight_kg, dispatched_at)
VALUES (101, 102, 101, 101, 103, '00000000-0000-0000-0000-000000000101', 181.25, 0.750,
        TIMESTAMP '2026-11-04 07:45:00');
