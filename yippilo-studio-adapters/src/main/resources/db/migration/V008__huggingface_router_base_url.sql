-- Hugging Face retired api-inference.huggingface.co (the host no longer resolves). Move the seeded
-- provider to the Inference Providers router. Custom base URLs are left untouched.
UPDATE ai_providers
SET base_url = 'https://router.huggingface.co', updated_at = now()
WHERE provider_code = 'huggingface'
  AND base_url IN ('https://api-inference.huggingface.co', 'https://api-inference.huggingface.co/');
