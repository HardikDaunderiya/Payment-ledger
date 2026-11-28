-- Optimistic lock on transactions, so concurrent lifecycle calls on the same
-- payment (capture vs reverse, double refund) cannot both commit.
ALTER TABLE transactions ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
