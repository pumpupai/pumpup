package pumpup.external;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.infra.auth.PUPrincipal;

/// Product analytics and server-side error tracking seam.
public interface AnalyticsService {

  /// Capture a server-side fault tagged with `surface` (never throws).
  void captureException(Throwable ex, String surface);

  /// Capture a server-side fault with extra `context` properties (never throws).
  void captureException(Throwable ex, String surface, Map<String, Object> context);

  /// Capture an event for an explicit user (no auth context required).
  void capture(String event, User user);

  /// Capture an event for the current principal with no extra properties.
  void capture(String event);

  /// Capture an event for the current principal; skipped if unauthenticated.
  void capture(String event, Map<String, Object> data);

  /// Capture an event for an explicit principal outside the request auth context.
  void capture(String event, Map<String, Object> properties, PUPrincipal p);

  /// Capture an event attributed to `tenantId` with no acting user.
  void captureForTenant(String event, ObjectId tenantId, Map<String, Object> properties);

  /// Capture an event for `userId` under `tenantId` outside the request auth context.
  void captureForUser(String event, ObjectId tenantId, ObjectId userId, Map<String, Object> properties);

  /// Identify a user in the analytics backend.
  void userIdentify(User user);

  /// Identify a tenant group in the analytics backend.
  void groupIdentify(Tenant tenant);
}
