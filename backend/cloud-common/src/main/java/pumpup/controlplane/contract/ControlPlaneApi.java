package pumpup.controlplane.contract;

import module java.base;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;
import pumpup.controlplane.contract.ControlPlaneTypes.RecordTurnReq;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyReq;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyResp;

/// HTTP contract between an authenticated tenant pod and the private Control Plane.
@HttpExchange("/internal/tenant")
public interface ControlPlaneApi {

  /// Returns the tenant's resolved plan, feature flags, run limits, credit balance, and portal URL.
  @GetExchange("/entitlements")
  EntitlementsResp getEntitlements();

  /// Reports one agent turn's token usage for Metronome billing.
  @PostExchange("/usage/turns")
  void recordTurn(@RequestBody RecordTurnReq req);

  /// Verifies an opaque org API key against Clerk and confirms it belongs to the authenticated tenant.
  @PostExchange("/auth/verify-api-key")
  VerifyApiKeyResp verifyApiKey(@RequestBody VerifyApiKeyReq req);

  /// Returns the Clerk user ids of the authenticated tenant's org admins (`org:admin`).
  @GetExchange("/admins")
  List<String> listAdmins();

  /// Returns the Clerk user ids of all the authenticated tenant's org members.
  @GetExchange("/members")
  List<String> listMembers();
}
