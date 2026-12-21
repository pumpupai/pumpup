package pumpup.oss;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;

/// TODO(phase-2): Keep as no-op (or optional OpenTelemetry/structured log sink) for OSS privacy.
@Service
public class NoOpAnalyticsService implements AnalyticsService {

  @Override
  public void captureException(Throwable ex, String surface) {
  }

  @Override
  public void captureException(Throwable ex, String surface, Map<String, Object> context) {
  }

  @Override
  public void capture(String event, User user) {
  }

  @Override
  public void capture(String event) {
  }

  @Override
  public void capture(String event, Map<String, Object> data) {
  }

  @Override
  public void capture(String event, Map<String, Object> properties, PUPrincipal p) {
  }

  @Override
  public void captureForTenant(String event, ObjectId tenantId, Map<String, Object> properties) {
  }

  @Override
  public void captureForUser(String event, ObjectId tenantId, ObjectId userId, Map<String, Object> properties) {
  }

  @Override
  public void userIdentify(User user) {
  }

  @Override
  public void groupIdentify(Tenant tenant) {
  }
}
