ALTER TABLE harness_run ADD COLUMN runtime text CHECK (runtime IN ('java','dsh')),
    ADD COLUMN termination text;
ALTER TABLE model_call_log ADD COLUMN run_id uuid REFERENCES harness_run(run_id) ON DELETE SET NULL,
    ADD COLUMN round_no integer CHECK (round_no BETWEEN 1 AND 8), ADD COLUMN diagnostic jsonb;
CREATE INDEX model_call_run_round ON model_call_log(run_id,round_no) WHERE run_id IS NOT NULL;
ALTER TABLE harness_tool_execution ADD COLUMN round_no integer CHECK (round_no BETWEEN 1 AND 8),
    ADD COLUMN diagnostic jsonb;
