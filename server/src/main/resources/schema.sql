CREATE TABLE IF NOT EXISTS users (
 id BIGSERIAL PRIMARY KEY, full_name VARCHAR(150) NOT NULL,
 login VARCHAR(50) UNIQUE NOT NULL, email VARCHAR(150) UNIQUE NOT NULL,
 password_hash VARCHAR(100) NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS products (
 id BIGSERIAL PRIMARY KEY, sku VARCHAR(50) UNIQUE NOT NULL,
 name VARCHAR(150) NOT NULL, category VARCHAR(80) NOT NULL, unit VARCHAR(16) NOT NULL,
 min_stock NUMERIC(14,3) NOT NULL DEFAULT 0 CHECK(min_stock>=0)
);
CREATE TABLE IF NOT EXISTS stock_documents (
 id BIGSERIAL PRIMARY KEY, number VARCHAR(50) UNIQUE NOT NULL,
 author_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
 type VARCHAR(7) NOT NULL CHECK(type IN ('RECEIPT','ISSUE')),
 status VARCHAR(6) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','POSTED')),
 note VARCHAR(500) NOT NULL DEFAULT '', created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 posted_at TIMESTAMPTZ,
 CHECK((status='DRAFT' AND posted_at IS NULL) OR (status='POSTED' AND posted_at IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS document_lines (
 document_id BIGINT NOT NULL REFERENCES stock_documents(id) ON DELETE CASCADE,
 product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
 quantity NUMERIC(14,3) NOT NULL CHECK(quantity>0), PRIMARY KEY(document_id,product_id)
);
CREATE INDEX IF NOT EXISTS ix_lines_product ON document_lines(product_id);
CREATE OR REPLACE VIEW stock_balances AS
SELECT p.id AS product_id, COALESCE(SUM(CASE WHEN d.status='POSTED' AND d.type='RECEIPT' THEN l.quantity WHEN d.status='POSTED' AND d.type='ISSUE' THEN -l.quantity ELSE 0 END),0) AS quantity
FROM products p LEFT JOIN document_lines l ON l.product_id=p.id LEFT JOIN stock_documents d ON d.id=l.document_id GROUP BY p.id;
