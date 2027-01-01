-- V025: audited creator override of the publication quality gate (P3.3, REQ-VQ-09).
--
-- An override is bound to exactly one render attempt: a report is immutable per render, and a
-- re-render gets a new render id, so an old override can never authorize a newer (failing) render.
-- The blocking codes that were overridden are stored with the reason, so the record never pretends
-- the checks passed — it records that a named human chose to publish anyway.

CREATE TABLE quality_gate_overrides (
    id                   UUID PRIMARY KEY,
    user_id              UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    video_project_id     UUID NOT NULL REFERENCES video_projects (id) ON DELETE CASCADE,
    render_id            UUID NOT NULL REFERENCES video_renders (id) ON DELETE CASCADE,
    report_check_version VARCHAR(16) NOT NULL,
    blocking_codes       VARCHAR(400) NOT NULL,
    reason               VARCHAR(500) NOT NULL,
    created_by           UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX quality_gate_overrides_render_idx ON quality_gate_overrides (render_id);
CREATE INDEX quality_gate_overrides_user_idx ON quality_gate_overrides (user_id, created_at DESC);
