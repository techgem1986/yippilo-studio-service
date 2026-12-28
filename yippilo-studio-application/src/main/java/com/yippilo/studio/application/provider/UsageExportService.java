package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.domain.provider.GenerationUsage;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Usage report export (FR-BILL-010): CSV or JSON of the workspace usage records. Costs keep their
 * {@code costType} so an export never presents an estimate as a provider-reported actual cost.
 */
public final class UsageExportService {

  /** Export document with its content type and file name. */
  public record ExportFile(String fileName, String contentType, byte[] content) {}

  private static final int PAGE_SIZE = 200;
  private static final int MAX_ROWS = 10_000;
  private static final String CSV_HEADER =
      "id,providerId,modelId,task,billingMode,status,inputTokens,outputTokens,estimatedCost,"
          + "actualCost,costType,usageSource,currency,idempotencyKey,createdAt";

  private final UsageQueryService usageQueryService;

  public UsageExportService(UsageQueryService usageQueryService) {
    this.usageQueryService = usageQueryService;
  }

  public ExportFile export(UUID actorUserId, UUID workspaceId, String format) {
    String normalized =
        format == null || format.isBlank() ? "csv" : format.trim().toLowerCase(Locale.ROOT);
    if (!normalized.equals("csv") && !normalized.equals("json")) {
      throw ApplicationException.validation("INVALID_EXPORT_FORMAT", "format must be csv or json.");
    }
    List<GenerationUsage> rows = collect(actorUserId, workspaceId);
    boolean json = normalized.equals("json");
    return new ExportFile(
        "usage-" + workspaceId + (json ? ".json" : ".csv"),
        json ? "application/json" : "text/csv",
        (json ? toJson(rows) : toCsv(rows)).getBytes(StandardCharsets.UTF_8));
  }

  private List<GenerationUsage> collect(UUID actorUserId, UUID workspaceId) {
    List<GenerationUsage> rows = new ArrayList<>();
    int page = 0;
    while (rows.size() < MAX_ROWS) {
      var result = usageQueryService.usage(actorUserId, workspaceId, page, PAGE_SIZE);
      rows.addAll(result.items());
      if (result.items().size() < PAGE_SIZE) {
        break;
      }
      page++;
    }
    return rows.size() > MAX_ROWS ? rows.subList(0, MAX_ROWS) : rows;
  }

  private static String toCsv(List<GenerationUsage> rows) {
    StringBuilder builder = new StringBuilder(CSV_HEADER).append('\n');
    for (GenerationUsage usage : rows) {
      builder
          .append(usage.id())
          .append(',')
          .append(usage.providerId())
          .append(',')
          .append(usage.modelId() == null ? "" : usage.modelId())
          .append(',')
          .append(usage.task().name())
          .append(',')
          .append(usage.billingMode().name())
          .append(',')
          .append(usage.status().name())
          .append(',')
          .append(usage.inputTokens() == null ? "" : usage.inputTokens())
          .append(',')
          .append(usage.outputTokens() == null ? "" : usage.outputTokens())
          .append(',')
          .append(amount(usage.estimatedCost()))
          .append(',')
          .append(usage.actualCost() == null ? "" : amount(usage.actualCost()))
          .append(',')
          .append(usage.costType().name())
          .append(',')
          .append(usage.usageSource().name())
          .append(',')
          .append(usage.currency())
          .append(',')
          .append(csv(usage.idempotencyKey()))
          .append(',')
          .append(usage.createdAt())
          .append('\n');
    }
    return builder.toString();
  }

  private static String toJson(List<GenerationUsage> rows) {
    StringBuilder builder = new StringBuilder("[");
    for (int index = 0; index < rows.size(); index++) {
      GenerationUsage usage = rows.get(index);
      if (index > 0) {
        builder.append(',');
      }
      builder
          .append("{\"id\":\"")
          .append(usage.id())
          .append("\",")
          .append("\"providerId\":\"")
          .append(usage.providerId())
          .append("\",")
          .append("\"modelId\":")
          .append(usage.modelId() == null ? "null" : "\"" + usage.modelId() + "\"")
          .append(',')
          .append("\"task\":\"")
          .append(usage.task().name())
          .append("\",")
          .append("\"billingMode\":\"")
          .append(usage.billingMode().name())
          .append("\",")
          .append("\"status\":\"")
          .append(usage.status().name())
          .append("\",")
          .append("\"inputTokens\":")
          .append(usage.inputTokens() == null ? "null" : usage.inputTokens())
          .append(',')
          .append("\"outputTokens\":")
          .append(usage.outputTokens() == null ? "null" : usage.outputTokens())
          .append(',')
          .append("\"estimatedCost\":")
          .append(amount(usage.estimatedCost()))
          .append(',')
          .append("\"actualCost\":")
          .append(usage.actualCost() == null ? "null" : amount(usage.actualCost()))
          .append(',')
          .append("\"costType\":\"")
          .append(usage.costType().name())
          .append("\",")
          .append("\"usageSource\":\"")
          .append(usage.usageSource().name())
          .append("\",")
          .append("\"currency\":\"")
          .append(usage.currency())
          .append("\",")
          .append("\"createdAt\":\"")
          .append(usage.createdAt())
          .append("\"}");
    }
    return builder.append("]").toString();
  }

  private static String amount(BigDecimal value) {
    return value == null ? "0" : value.stripTrailingZeros().toPlainString();
  }

  private static String csv(String value) {
    if (value == null) {
      return "";
    }
    if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
      return '"' + value.replace("\"", "\"\"") + '"';
    }
    return value;
  }
}
