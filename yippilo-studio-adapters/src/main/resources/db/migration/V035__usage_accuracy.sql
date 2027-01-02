-- Admin-entered prices live apart from discovered metadata so that re-discovery cannot erase them.
ALTER TABLE provider_models ADD COLUMN price_override JSONB;

ALTER TABLE generation_usage ADD COLUMN cost_known BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE generation_usage ADD COLUMN attempts INTEGER NOT NULL DEFAULT 1;

-- A successful call with a zero estimate and no reported charge had no price to estimate from.
UPDATE generation_usage SET cost_known = FALSE
 WHERE status = 'SUCCEEDED' AND actual_cost IS NULL AND estimated_cost = 0;

-- Image and character counts are exact, not estimates.
UPDATE generation_usage SET usage_source = 'MEASURED'
 WHERE status = 'SUCCEEDED' AND usage_source = 'ESTIMATED' AND unit IN ('image', 'character');
