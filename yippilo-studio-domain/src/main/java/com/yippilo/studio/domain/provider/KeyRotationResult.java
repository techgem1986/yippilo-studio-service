package com.yippilo.studio.domain.provider;

/** Result of a transactional credential key-rotation pass (FR-AI-003, SRS §10.1 token rotation). */
public record KeyRotationResult(
    String previousKeyVersion, String activeKeyVersion, int reencryptedCredentials) {}
