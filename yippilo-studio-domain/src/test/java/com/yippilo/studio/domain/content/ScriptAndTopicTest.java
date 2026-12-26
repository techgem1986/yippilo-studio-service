package com.yippilo.studio.domain.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScriptAndTopicTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

  @Test
  void topicValidatesTitleScoreAndStatusTransitions() {
    Topic topic =
        new Topic(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            "  A sharp title  ",
            "Contrarian",
            88,
            TopicStatus.IDEA,
            NOW);
    assertThat(topic.title()).isEqualTo("A sharp title");
    assertThat(topic.withStatus(TopicStatus.SELECTED).status()).isEqualTo(TopicStatus.SELECTED);

    assertThatThrownBy(() ->
            new Topic(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                " ",
                "",
                10,
                TopicStatus.IDEA,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Topic(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Title",
                "",
                101,
                TopicStatus.IDEA,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void scriptBodyVersionAndStatusTransitionsPreserveIdentity() {
    Script script =
        new Script(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            "Topic title",
            "[HOOK]\nHook line\n\n[SCENE 1]\nScene body",
            1,
            ScriptStatus.DRAFT,
            7,
            3,
            Map.of(),
            NOW,
            NOW);

    Script edited = script.withBody("Edited body", 2, 1, ScriptStatus.DRAFT, NOW.plusSeconds(5));
    assertThat(edited.id()).isEqualTo(script.id());
    assertThat(edited.body()).isEqualTo("Edited body");
    assertThat(edited.version()).isEqualTo(1);

    Script versioned = edited.withVersion(2, NOW.plusSeconds(10));
    assertThat(versioned.version()).isEqualTo(2);
    assertThat(versioned.body()).isEqualTo("Edited body");

    Script approved = versioned.withStatus(ScriptStatus.APPROVED, NOW.plusSeconds(15));
    assertThat(approved.status()).isEqualTo(ScriptStatus.APPROVED);
    assertThat(
            approved
                .withPlatformMetadata(
                    Map.<String, Object>of("youtube", Map.of("title", "T")), NOW.plusSeconds(20))
                .platformMetadata())
        .containsKey("youtube");
  }

  @Test
  void scriptRejectsBlankBodyAndInvalidVersions() {
    assertThatThrownBy(() ->
            new Script(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Title",
                " ",
                1,
                ScriptStatus.DRAFT,
                0,
                0,
                Map.of(),
                NOW,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new ScriptVersion(UUID.randomUUID(), UUID.randomUUID(), 0, "note", "body", 1, 1, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void promptTemplateKeyAndVersionValidation() {
    PromptTemplate template =
        new PromptTemplate(
            UUID.randomUUID(), UUID.randomUUID(), "topic_ideas", PromptKind.TOPIC, 1, NOW, NOW);
    assertThat(template.withActiveVersion(2, NOW).activeVersion()).isEqualTo(2);
    assertThat(PromptKind.parse("metadata")).isEqualTo(PromptKind.METADATA);

    assertThatThrownBy(() ->
            new PromptTemplate(
                UUID.randomUUID(), UUID.randomUUID(), "Bad Key!", PromptKind.TOPIC, 1, NOW, NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new PromptTemplateVersion(UUID.randomUUID(), UUID.randomUUID(), 1, "  ", null, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void platformMetadataCopiesEverySection() {
    PlatformMetadata metadata =
        new PlatformMetadata(
            UUID.randomUUID(),
            Map.of("title", "YouTube title", "tags", List.of("ai")),
            Map.of("description", "Facebook copy"),
            Map.of("caption", "Instagram caption"));
    assertThat(metadata.toMap())
        .containsKeys("youtube", "facebook", "instagram")
        .containsEntry("facebook", Map.of("description", "Facebook copy"));
  }
}
