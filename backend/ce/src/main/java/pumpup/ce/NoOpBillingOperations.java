package pumpup.ce;

import org.springframework.stereotype.Service;

import pumpup.common.auth.Plan;
import pumpup.core.billing.BillingOperations;
import pumpup.domain.run.Run;

@Service
public class NoOpBillingOperations implements BillingOperations {

  @Override
  public void assertCanStartRun() {
    // no-op in CE Phase 1
  }

  @Override
  public void recordTurn(Run run, int turn, String model, TurnUsage usage) {
    // no-op in CE Phase 1
  }

  @Override
  public BillingStatus getStatus() {
    return new BillingStatus(Plan.FREE, false, false, true, 0.0, null, null, null);
  }
}
