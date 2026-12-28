-- One sale per checkout (TASK-31). NULL for sales made before this change. Portable SQL: works on H2 and PostgreSQL.
ALTER TABLE sales ADD COLUMN checkout_key UUID;
ALTER TABLE sales ADD CONSTRAINT uq_sales_checkout_key UNIQUE (checkout_key);
