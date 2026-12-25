package com.yippilo.studio.api.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.yippilo.studio.application.shared.ApplicationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class ApiExceptionHandlerTest {

  private final MockMvc mockMvc =
      MockMvcBuilders.standaloneSetup(new FailingController())
          .setControllerAdvice(new ApiExceptionHandler(), new WebExceptionHandler())
          .build();

  @Test
  void mapsApplicationExceptionToProblemDetail() throws Exception {
    MockHttpServletResponse response =
        mockMvc.perform(get("/test/missing")).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getContentType()).contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    assertThat(response.getContentAsString())
        .contains("\"code\":\"THING_NOT_FOUND\"")
        .contains("\"type\":\"https://yippilo.local/problems/thing_not_found\"")
        .contains("\"instance\":\"/test/missing\"")
        .contains("\"detail\":\"Thing missing\"");
  }

  @Test
  void hidesUnexpectedExceptionDetails() throws Exception {
    MockHttpServletResponse response = mockMvc.perform(get("/test/boom")).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(response.getContentAsString())
        .contains("\"code\":\"INTERNAL_ERROR\"")
        .doesNotContain("secret internals");
  }

  @RestController
  static class FailingController {

    @GetMapping("/test/missing")
    String missing() {
      throw ApplicationException.notFound("THING_NOT_FOUND", "Thing missing");
    }

    @GetMapping("/test/boom")
    String boom() {
      throw new IllegalStateException("secret internals");
    }
  }
}
