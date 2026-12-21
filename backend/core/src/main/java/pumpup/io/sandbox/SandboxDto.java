package pumpup.io.sandbox;

import module java.base;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

import org.bson.Document;

import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowResult;

/// Requests and responses of the sandbox RPC surface (`tables.*`, `reports.*`, `scratchPad.*`).
public final class SandboxDto {
  private SandboxDto() {
  }

  /// The most rows one bulk write takes.
  static final int BULK_MAX_ROWS = 1_000;

  /// @param filter, sort, fields as the `findRows` tool takes them, on the fields of the rows' data
  /// @param limit at most [TableService#SANDBOX_MAX_ROWS], the default
  public record FindReq(@NotBlank String table, Document filter, Document sort, List<String> fields,
      @Min(1) @Max(TableService.SANDBOX_MAX_ROWS) @Nullable Integer limit) {
  }

  public record AggregateReq(@NotBlank String table, List<Document> pipeline) {
  }

  /// @param rows each row's data, or each document the pipeline made
  public record RowsResp(List<Document> rows) {
  }

  public record BulkRowsReq(@NotBlank String table, @Size(min = 1, max = BULK_MAX_ROWS) List<Document> rows) {
  }

  /// @param patches row key → its patch
  public record BulkUpdateReq(@NotBlank String table,
      @Size(min = 1, max = BULK_MAX_ROWS) Map<String, AtomicPatch> patches) {
  }

  public record CountResp(int count) {
  }

  /// @param results each row's result, in the order of the request's patches
  public record RowResultsResp(List<RowResult> results) {
  }

  public record DeleteRowReq(@NotBlank String table, @NotBlank String key) {
  }

  /// @param path the report file, relative to the workspace root (`out/reports/<name>.json`)
  /// @param replace replace a working or output file of the same name rather than refuse it
  /// @param publish also put the report on the project's Results page
  public record SaveReportReq(@NotBlank String path, AttachArea area, boolean replace, boolean publish) {
  }

  /// @param paths each saved file's path on the run
  public record PathsResp(List<String> paths) {
  }

  public record ScratchPadResp(Document scratchPad) {
  }
}
