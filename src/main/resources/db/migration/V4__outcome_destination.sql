-- Older events lack a provable destination. Preserve their receipts unchanged.
alter table outcome add column destination text
    check (destination ~ '^[0-9]{10}$');
