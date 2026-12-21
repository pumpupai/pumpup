package pumpup.external;

import org.bson.types.ObjectId;

import pumpup.domain.auth.User;

/// Notification platform seam: user identification, SPA feed/Slack tokens, and preference center links.
public interface NotificationService {

  /// Register or update `user` with the notification backend.
  void identifyUser(User user);

  /// Mint a short-lived SPA notification feed token for `userId`.
  String issueUserToken(ObjectId userId);

  /// Mint an org-level Slack settings token for `userId` in `tenantId`.
  String issueSlackToken(ObjectId userId, ObjectId tenantId);

  /// Mint a project-level Slack channel token for `userId` in `tenantId` / `projectId`.
  String issueProjectSlackToken(ObjectId userId, ObjectId tenantId, ObjectId projectId);

  /// Hosted notification preference center URL for `userId`.
  String mkPreferencesUrl(ObjectId userId);
}
