package pumpup.io.rpc;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.core.billing.BillingOperations;
import pumpup.core.billing.BillingOperations.BillingStatus;
import pumpup.io.rpc.dto.CommonDto.Unit;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `billing.*` — read-only billing status for the SPA (plan, credits, delinquency, and external billing portal URL).
@Service
@RpcEndpoint(prefix = "billing", surface = "spa")
@RequiredArgsConstructor
public class BillingEndpoint implements RpcBean {

  private final BillingOperations billingOperations;

  /// `billing.status` — plan, card, delinquency, cached credit balance, scheduled downgrade, and portal URL.
  /// Query, no role gate.
  @Query
  public BillingStatus status(Unit in) {
    return billingOperations.getStatus();
  }
}
