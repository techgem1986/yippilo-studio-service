# Art-style preview thumbnails

The `studio-art-styles/<styleId>.jpg` files (in `yippilo-studio-adapters/src/main/resources/`, served by
`GET /api/v1/journey/art-styles/{styleId}/preview`) and their copies in
`yippilo-studio-ui/public/art-styles/` (demo transport) are renders of one sample scene per style.

- **Model**: the routed IMAGE_GENERATION model of the local stack — Cloudflare Workers AI
  `@cf/black-forest-labs/flux-1-schnell` (see `ai_providers` / `task_model_mappings`).
- **Prompt**: `scenes.json` → `<prompt> | visual style: <hint>`, i.e. exactly the composition
  `MediaGenerationService.composeVisualPrompt` applies to video frames, so the thumbnail shows what a
  video in that style looks like.
- **Output**: the model returns 1024×1024; each image is centre-cropped to 3:4 and scaled to
  480×640 JPEG (`ffmpeg -i in.png -vf
  scale=480:640:force_original_aspect_ratio=increase,crop=480:640 -q:v 3 out.jpg`).
- Cloudflare's prompt filter rejects some phrasings (error 8007); `scenes.json` holds wording that
  passes. Rewrite the prompt, not the style hint, if a scene needs regenerating. The app itself
  handles a rejection by retrying once with `VisualPromptSanitizer`'s neutral wording, so future
  renders do not need hand-editing.
