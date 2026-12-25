package com.yippilo.studio.application.provider.ai;

import java.math.BigDecimal;

/** Text generation capability port (SRS §5.4). */
public interface TextGenerationProvider {

  record TextGenerationRequest(
      CredentialContext context,
      String externalModelId,
      String systemPrompt,
      String prompt,
      int maxOutputTokens,
      String requestId) {}

  record TextGenerationResult(
      String text,
      TokenUsage usage,
      BigDecimal reportedCostUsd,
      String providerRequestId,
      long latencyMs) {}

  TextGenerationResult generate(TextGenerationRequest request);
}
