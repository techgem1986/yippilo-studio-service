package com.yippilo.studio.api.provider;

import static com.yippilo.studio.api.provider.ProviderDtos.UsageRecordPageResponse;
import static com.yippilo.studio.api.provider.ProviderDtos.UsageSummaryResponse;

import com.yippilo.studio.api.web.WorkspaceContextResolver;
import com.yippilo.studio.api.web.WorkspaceContextResolver.WorkspaceContext;
import com.yippilo.studio.application.provider.UsageExportService;
import com.yippilo.studio.application.provider.UsageQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Workspace-scoped usage summary and usage history (FR-AI-010, FR-BILL-004..006). */
@RestController
@RequestMapping("/api/v1/usage")
@Tag(name = "Billing")
public class UsageController {

  private final UsageQueryService usageQueryService;
  private final UsageExportService usageExportService;
  private final WorkspaceContextResolver contextResolver;

  public UsageController(
      UsageQueryService usageQueryService,
      UsageExportService usageExportService,
      WorkspaceContextResolver contextResolver) {
    this.usageQueryService = usageQueryService;
    this.usageExportService = usageExportService;
    this.contextResolver = contextResolver;
  }

  @GetMapping("/summary")
  @Operation(
      summary = "Usage summary with provider token/request counts and estimated vs actual cost")
  public UsageSummaryResponse summary(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return UsageSummaryResponse.from(
        usageQueryService.summary(context.userId(), context.workspaceId(), from, to));
  }

  @GetMapping("/transactions")
  @Operation(summary = "Paginated usage records for the workspace")
  public UsageRecordPageResponse transactions(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    return UsageRecordPageResponse.from(
        usageQueryService.usage(context.userId(), context.workspaceId(), page, size));
  }

  @GetMapping("/export")
  @Operation(summary = "Export usage records as CSV or JSON")
  public ResponseEntity<byte[]> export(
      @RequestParam(defaultValue = "csv") String format,
      Authentication authentication,
      HttpServletRequest request) {
    WorkspaceContext context = contextResolver.resolve(authentication, request);
    UsageExportService.ExportFile file =
        usageExportService.export(context.userId(), context.workspaceId(), format);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_TYPE, file.contentType())
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.fileName() + "\"")
        .body(file.content());
  }
}
