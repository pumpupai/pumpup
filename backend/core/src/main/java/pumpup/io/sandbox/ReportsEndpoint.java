package pumpup.io.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.report.ReportService;
import pumpup.io.sandbox.SandboxDto.PathsResp;
import pumpup.io.sandbox.SandboxDto.SaveReportReq;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `reports.*` — saving a report that `pumpup.report` wrote in the sandbox.
@Service
@RpcEndpoint(prefix = "reports", surface = "sandbox")
@RequiredArgsConstructor
public class ReportsEndpoint implements RpcBean {

  private final ReportService reportService;
  private final RunWorkspaceService workspaceService;
  private final SandboxAccess access;

  /// `reports.save` — check the report and put it and its files in the run's working or output files, and with
  /// `publish` the report on the project's Results page too; returns their paths on the run.
  @Mutation
  public PathsResp save(SaveReportReq in) {
    var run = access.findWritableRun();
    var agent = access.findAgent();
    try {
      var saved = reportService.save(agent, run, in.path(), in.area(), in.replace());
      // the report alone: its datasets and images load through it
      if (in.publish())
        workspaceService.publishResults(agent, run, List.of(saved.getFirst()));
      var paths = saved.stream().map(a -> "%s/%s".formatted(in.area().dir, a.label())).toList();
      return new PathsResp(paths);
    } catch (Exception e) {
      // the services refuse with these, which the agent's tools show as is; Python needs the reason too
      switch (e) {
        case IllegalArgumentException _,IllegalStateException _ ->
          throw new ValidationException(Objects.requireNonNullElse(e.getMessage(), "report not saved"));
        // thrown sneakily, so javac cannot see it to catch on its own
        case NoSuchFileException f ->
          throw new ValidationException("%s is not a file in your workspace".formatted(f.getFile()));
        default -> throw e;
      }
    }
  }
}
