package com.yippilo.studio.domain.provider;

/** Generation modalities a provider/model may support (SRS §4.2, OpenAPI capability enum). */
public enum Capability {
  TEXT,
  IMAGE,
  VIDEO,
  SPEECH,
  TRANSCRIBE,
  MUSIC,
  VISION
}
