package com.yippilo.studio.adapters.provider;

import com.google.api.client.http.HttpResponseException;
import com.google.api.gax.retrying.RetrySettings;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.ServiceOptions;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryException;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.FieldValueList;
import com.google.cloud.bigquery.QueryJobConfiguration;
import com.google.cloud.bigquery.QueryParameterValue;
import com.google.cloud.http.HttpTransportOptions;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.billing.GoogleCloudBillingCredentials;
import com.yippilo.studio.application.provider.billing.port.ServiceAccountInspector;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Queries the Cloud Billing export with the BigQuery client library. Token and API hosts are fixed;
 * the key file's own {@code token_uri} is overridden so a crafted key cannot redirect the call.
 */
@Component
public class GoogleCloudBillingClient implements ServiceAccountInspector {

  /** Cost and usage of one SKU on one day. */
  public record ExportRow(
      LocalDate day,
      String currency,
      String sku,
      String unit,
      BigDecimal usage,
      BigDecimal cost,
      BigDecimal credits) {}

  private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
  private static final String BIGQUERY_URL = "https://bigquery.googleapis.com";
  private static final String SCOPE = "https://www.googleapis.com/auth/bigquery";
  private static final int TIMEOUT_MILLIS = 30_000;
  private static final Pattern PROJECT_ID = Pattern.compile("[a-z][a-z0-9-]{4,28}[a-z0-9]");
  private static final Pattern TABLE =
      Pattern.compile("[a-z][a-z0-9-]{4,28}[a-z0-9]\\.[A-Za-z0-9_]+\\.[A-Za-z0-9_]+");

  private final URI tokenUrl;
  private final String bigQueryUrl;

  @Autowired
  public GoogleCloudBillingClient() {
    this(TOKEN_URL, BIGQUERY_URL);
  }

  GoogleCloudBillingClient(String tokenUrl, String bigQueryUrl) {
    this.tokenUrl = URI.create(tokenUrl);
    this.bigQueryUrl = bigQueryUrl;
  }

  @Override
  public Identity inspect(String serviceAccountJson) {
    ServiceAccountCredentials account = parse(serviceAccountJson);
    return new Identity(account.getClientEmail(), account.getProjectId());
  }

  /** Daily cost and usage per SKU for the given billing service names, both days inclusive. */
  public List<ExportRow> dailyCosts(
      GoogleCloudBillingCredentials credentials,
      List<String> services,
      LocalDate from,
      LocalDate to) {
    if (!TABLE.matcher(credentials.exportTable()).matches()) {
      throw new ProviderCallException(
          ProviderFailureType.INVALID_REQUEST, "The billing export table name is invalid.");
    }
    String sql =
        "SELECT CAST(DATE(usage_start_time) AS STRING) AS day, currency,"
            + " sku.description AS sku, usage.pricing_unit AS unit,"
            + " CAST(SUM(usage.amount_in_pricing_units) AS STRING) AS quantity,"
            + " CAST(SUM(cost) AS STRING) AS cost,"
            + " CAST(SUM(IFNULL((SELECT SUM(c.amount) FROM UNNEST(credits) c), 0)) AS STRING)"
            + " AS credits FROM `"
            + credentials.exportTable()
            + "` WHERE usage_start_time >= @start AND usage_start_time < @end"
            + " AND service.description IN UNNEST(@services)"
            + " GROUP BY 1, 2, 3, 4 ORDER BY 1";
    QueryJobConfiguration query =
        QueryJobConfiguration.newBuilder(sql)
            .setUseLegacySql(false)
            .addNamedParameter("start", timestamp(from))
            .addNamedParameter("end", timestamp(to.plusDays(1)))
            .addNamedParameter(
                "services",
                QueryParameterValue.array(services.toArray(String[]::new), String.class))
            .setMaximumBytesBilled(1_000_000_000L)
            .setJobTimeoutMs((long) TIMEOUT_MILLIS)
            .build();

    try {
      List<ExportRow> rows = new ArrayList<>();
      for (FieldValueList row : bigQuery(credentials).query(query).iterateAll()) {
        rows.add(
            new ExportRow(
                LocalDate.parse(row.get(0).getStringValue()),
                row.get(1).getStringValue(),
                text(row, 2),
                text(row, 3),
                number(row, 4),
                number(row, 5),
                number(row, 6)));
      }
      return rows;
    } catch (BigQueryException exception) {
      throw failure(exception);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderCallException(
          ProviderFailureType.TIMEOUT, "The BigQuery query was interrupted.");
    }
  }

  private BigQuery bigQuery(GoogleCloudBillingCredentials credentials) {
    ServiceAccountCredentials account = parse(credentials.serviceAccountJson());
    return BigQueryOptions.newBuilder()
        .setCredentials(
            account.toBuilder().setTokenServerUri(tokenUrl).setScopes(List.of(SCOPE)).build())
        .setProjectId(account.getProjectId())
        .setHost(bigQueryUrl)
        .setTransportOptions(
            HttpTransportOptions.newBuilder()
                .setConnectTimeout(TIMEOUT_MILLIS)
                .setReadTimeout(TIMEOUT_MILLIS)
                .build())
        .setRetrySettings(
            ServiceOptions.getDefaultRetrySettings().toBuilder()
                .setMaxAttempts(3)
                .setTotalTimeoutDuration(Duration.ofMillis(TIMEOUT_MILLIS))
                .build())
        .build()
        .getService();
  }

  private static ProviderCallException failure(BigQueryException exception) {
    for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpResponseException response
          && response.getMessage() != null
          && response.getMessage().contains("invalid_grant")) {
        return new ProviderCallException(
            ProviderFailureType.AUTHENTICATION,
            "Google rejected the service account key. Create a new key and save it again.");
      }
    }
    return switch (exception.getCode()) {
      case 401, 403 ->
          new ProviderCallException(
              ProviderFailureType.AUTHENTICATION,
              "BigQuery refused the query. Grant the service account BigQuery Job User on the"
                  + " project and BigQuery Data Viewer on the billing export dataset, and check that"
                  + " the BigQuery API is enabled.");
      case 404 ->
          new ProviderCallException(
              ProviderFailureType.INVALID_REQUEST,
              "The billing export table was not found. Check the project, dataset and table name."
                  + " A new export can take a few hours to create the table.");
      default ->
          new ProviderCallException(
              ProviderFailureType.UNKNOWN,
              "The BigQuery billing query failed"
                  + (exception.getReason() == null ? "." : " (" + exception.getReason() + ")."));
    };
  }

  private static QueryParameterValue timestamp(LocalDate day) {
    return QueryParameterValue.timestamp(
        day.atStartOfDay().toEpochSecond(ZoneOffset.UTC) * 1_000_000);
  }

  private static String text(FieldValueList row, int index) {
    return row.get(index).isNull() ? null : row.get(index).getStringValue();
  }

  private static BigDecimal number(FieldValueList row, int index) {
    return row.get(index).isNull()
        ? BigDecimal.ZERO
        : new BigDecimal(row.get(index).getStringValue());
  }

  private static ServiceAccountCredentials parse(String json) {
    ServiceAccountCredentials account;
    try {
      account =
          ServiceAccountCredentials.fromStream(
              new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    } catch (IOException | RuntimeException exception) {
      // The cause is dropped so key material cannot end up in a message or log.
      throw new IllegalArgumentException(
          "Paste the full JSON key file of a Google Cloud service account.");
    }
    if (account.getProjectId() == null || !PROJECT_ID.matcher(account.getProjectId()).matches()) {
      throw new IllegalArgumentException(
          "Paste the full JSON key file of a Google Cloud service account.");
    }
    return account;
  }
}
