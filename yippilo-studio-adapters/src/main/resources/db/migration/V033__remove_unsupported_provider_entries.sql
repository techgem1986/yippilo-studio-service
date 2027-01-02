-- Remove unsupported provider entries and their credentials/models; preserve generation usage history.
UPDATE task_model_mappings tm
SET model_id = CASE
      WHEN tm.model_id IN (
        SELECT model.id
        FROM provider_models model
        JOIN ai_providers provider ON provider.id = model.provider_id
        WHERE provider.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
          OR provider.custom_endpoint
      ) THEN NULL
      ELSE tm.model_id
    END,
    fallback_model_id = CASE
      WHEN tm.fallback_model_id IN (
        SELECT model.id
        FROM provider_models model
        JOIN ai_providers provider ON provider.id = model.provider_id
        WHERE provider.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
          OR provider.custom_endpoint
      ) THEN NULL
      ELSE tm.fallback_model_id
    END,
    updated_at = now()
WHERE tm.model_id IN (
        SELECT model.id
        FROM provider_models model
        JOIN ai_providers provider ON provider.id = model.provider_id
        WHERE provider.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
          OR provider.custom_endpoint
      )
   OR tm.fallback_model_id IN (
        SELECT model.id
        FROM provider_models model
        JOIN ai_providers provider ON provider.id = model.provider_id
        WHERE provider.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
          OR provider.custom_endpoint
      );

DELETE FROM budget_limits bl
USING provider_credentials pc
JOIN ai_providers p ON p.id = pc.provider_id
WHERE bl.scope = 'CREDENTIAL'
  AND bl.target_id = pc.id
  AND (
    p.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
    OR p.custom_endpoint
  );

DELETE FROM provider_balance_snapshots pbs
USING ai_providers p
WHERE pbs.provider_id = p.id
  AND (
    p.provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
    OR p.custom_endpoint
  );

DELETE FROM ai_providers
WHERE provider_code IN ('deepgram', 'openrouter', 'pollinations', 'openai_compatible')
   OR custom_endpoint;
