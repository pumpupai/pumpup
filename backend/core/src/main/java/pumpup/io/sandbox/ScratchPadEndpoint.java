package pumpup.io.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.domain.common.AtomicPatch;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.project.ProjectService.ScratchPadResult;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.sandbox.SandboxDto.ScratchPadResp;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `scratchPad.*` — the project's scratch pad for Python in the sandbox.
@Service
@RpcEndpoint(prefix = "scratchPad", surface = "sandbox")
@RequiredArgsConstructor
public class ScratchPadEndpoint implements RpcBean {

  private final ProjectService projectService;
  private final ProjectRepository projectRepository;
  private final SandboxAccess access;

  /// `scratchPad.get` — the whole pad.
  @Query
  public ScratchPadResp get(Unit in) {
    var project = projectRepository.findByIdThrow(access.getPrincipal().projectId());
    return new ScratchPadResp(project.scratchPad());
  }

  /// `scratchPad.patch` — one atomic patch of the pad, as the agent's `updateScratchPad` tool applies it.
  @Mutation
  public ScratchPadResult patch(AtomicPatch in) {
    access.findWritableRun();
    return projectService.patchScratchPad(access.getPrincipal().projectId(), in);
  }
}
