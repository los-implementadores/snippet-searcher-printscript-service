-- Distributed trace headers of the transaction that caused the event (issue #29): taken when the
-- event is stored, because OutboxRelay publishes it later from another thread, outside that
-- transaction. NULL when there is no APM agent.
ALTER TABLE outbox_message ADD COLUMN trace_headers TEXT;
