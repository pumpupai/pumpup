package pumpup.oss;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.domain.auth.User;
import pumpup.external.NotificationService;

/// TODO(phase-2): Replace with SMTP + Slack webhook + Mongo-backed read-state notification implementation.
@Service
public class NoOpNotificationService implements NotificationService {

  @Override
  public void identifyUser(User user) {
    // no-op in OSS Phase 1
  }

  @Override
  public String issueUserToken(ObjectId userId) {
    return "";
  }

  @Override
  public String issueSlackToken(ObjectId userId, ObjectId tenantId) {
    return "";
  }

  @Override
  public String issueProjectSlackToken(ObjectId userId, ObjectId tenantId, ObjectId projectId) {
    return "";
  }

  @Override
  public String mkPreferencesUrl(ObjectId userId) {
    return "";
  }
}
