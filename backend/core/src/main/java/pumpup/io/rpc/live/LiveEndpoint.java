package pumpup.io.rpc.live;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.core.live.Nudge;
import pumpup.core.live.NudgeService;
import pumpup.io.rpc.dto.CommonDto.Unit;
import com.pumpup.jrpc.api.AuthContext;
import com.pumpup.jrpc.api.EventEmitter;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;
import com.pumpup.jrpc.api.Subscription;

/// `live.*` — the tenant nudge stream behind the SPA's live updates.
@Service
@RpcEndpoint(prefix = "live", surface = "spa")
@RequiredArgsConstructor
public class LiveEndpoint implements RpcBean {

  /// How long a batch waits after its first nudge before it's sent — bounds a busy run to 1 batch a second.
  private static final Duration COALESCE = Duration.ofSeconds(1);

  private final NudgeService nudgeService;

  /// `live.watch` — stream the caller's tenant's [Nudge]s until the client disconnects, coalesced into
  /// deduplicated batches at most every [#COALESCE]. Subscription, no role gate.
  @Subscription
  public void watch(Unit in, AuthContext auth, EventEmitter<Nudge> emit) throws InterruptedException {
    var sub = nudgeService.register();
    try {
      // parks between nudges; a disconnect surfaces as a failed send or the keep-alive's interrupt,
      // shutdown as an interrupt
      while (true) {
        var batch = new ArrayList<Nudge>();
        batch.add(sub.queue().take());
        Thread.sleep(COALESCE);
        sub.queue().drainTo(batch);
        for (var nudge : batch.stream().distinct().toList())
          emit.send(nudge);
      }
    } finally {
      nudgeService.unregister(sub);
    }
  }
}
