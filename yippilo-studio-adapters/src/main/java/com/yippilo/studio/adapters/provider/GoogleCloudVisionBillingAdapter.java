package com.yippilo.studio.adapters.provider;

import java.util.List;
import org.springframework.stereotype.Component;

/** Cloud Vision API cost from the Cloud Billing export. */
@Component
public class GoogleCloudVisionBillingAdapter extends GoogleCloudBillingAdapter {

  public GoogleCloudVisionBillingAdapter(GoogleCloudBillingClient client) {
    super(client);
  }

  @Override
  public String providerCode() {
    return "google_vision";
  }

  @Override
  List<String> services() {
    return List.of("Cloud Vision API");
  }
}
