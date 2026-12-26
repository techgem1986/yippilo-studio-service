package com.yippilo.studio.application.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.shared.ApplicationException;
import java.util.List;
import org.junit.jupiter.api.Test;

class TopicIdeaParserTest {

  @Test
  void parsesPipeDelimitedIdeasWithTolerantFormatting() {
    String text =
        """
        Here are your ideas:
        1. Why the cheapest option is usually the trap | Contrarian | 88
        - "The 30-second test that reveals bad design" | Actionable | 71
        * A number that will change how you buy | Data story | 120
        Plain title without columns
        """;

    List<TopicIdeaParser.TopicIdea> ideas = TopicIdeaParser.parse(text);

    assertThat(ideas).hasSize(4);
    assertThat(ideas.get(0).title()).isEqualTo("Why the cheapest option is usually the trap");
    assertThat(ideas.get(0).angle()).isEqualTo("Contrarian");
    assertThat(ideas.get(0).score()).isEqualTo(88);
    assertThat(ideas.get(1).title()).isEqualTo("The 30-second test that reveals bad design");
    assertThat(ideas.get(2).score()).isEqualTo(100);
    assertThat(ideas.get(3).angle()).isEmpty();
    assertThat(ideas.get(3).score()).isEqualTo(75);
  }

  @Test
  void ignoresMarkdownFencesAndBlankResponses() {
    assertThat(TopicIdeaParser.parse("```\n```")).isEmpty();
    assertThat(TopicIdeaParser.parse("   ")).isEmpty();
    assertThat(TopicIdeaParser.parse("Idea one | Hook | 60")).hasSize(1);
  }

  @Test
  void parseOrThrowFailsWhenNoIdeasWereReturned() {
    assertThatThrownBy(() -> TopicIdeaParser.parseOrThrow("Here are your ideas:\n```text\n```"))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).code())
        .isEqualTo("TOPIC_GENERATION_EMPTY");
  }
}
