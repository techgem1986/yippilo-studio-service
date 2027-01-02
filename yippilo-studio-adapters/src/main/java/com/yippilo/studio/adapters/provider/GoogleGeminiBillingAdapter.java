package com.yippilo.studio.adapters.provider;

import java.util.List;
import org.springframework.stereotype.Component;

/** Gemini API cost from the Cloud Billing export. */
@Component
public class GoogleGeminiBillingAdapter extends GoogleCloudBillingAdapter {

  public GoogleGeminiBillingAdapter(GoogleCloudBillingClient client) {
    super(client);
  }

  @Override
  public String providerCode() {
    return "google_gemini";
  }

  @Override
  List<String> services() {
    return List.of("Gemini API", "Generative Language API");
  }
}
