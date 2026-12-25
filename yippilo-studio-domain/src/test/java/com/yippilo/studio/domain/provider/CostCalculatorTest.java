package com.yippilo.studio.domain.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {

  @Test
  void estimatesTextCostFromPerThousandTokenPrices() {
    Map<String, Object> pricing = Map.of("inputPer1k", 0.25, "outputPer1k", "1.00");
    assertThat(CostCalculator.estimateText(pricing, 2000, 1000))
        .contains(new BigDecimal("1.500000"));
    assertThat(CostCalculator.currencyOf(Map.of("inputPer1k", 0.25))).isEqualTo("USD");
  }

  @Test
  void reportsUnknownWhenPricingMetadataIsAbsent() {
    assertThat(CostCalculator.estimateText(Map.of(), 1000, 100)).isEmpty();
    assertThat(CostCalculator.estimateImage(Map.of("inputPer1k", 1.0), 1)).isEmpty();
  }

  @Test
  void estimatesImageSpeechAndVideoCosts() {
    assertThat(CostCalculator.estimateImage(Map.of("perImage", 0.04), 3))
        .contains(new BigDecimal("0.120000"));
    assertThat(CostCalculator.estimateSpeech(Map.of("per1kChars", 0.30), 2500))
        .contains(new BigDecimal("0.750000"));
    assertThat(CostCalculator.estimateVideo(Map.of("perSecond", "0.10"), 30))
        .contains(new BigDecimal("3.000000"));
    assertThat(CostCalculator.estimateMinutes(Map.of("perMinute", 0.006), new BigDecimal("2.5")))
        .contains(new BigDecimal("0.015000"));
  }

  @Test
  void honoursCurrencyMetadataAndIgnoresNegativePrices() {
    assertThat(CostCalculator.currencyOf(Map.of("currency", "eur"))).isEqualTo("EUR");
    assertThat(CostCalculator.estimateImage(Map.of("perImage", -1), 1)).isEmpty();
  }
}
