package pumpup.io.api.misc;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/// Inbound third-party webhooks, public under `/webhooks/**` — not `/api/**` (unserved), despite the
/// package. Billing and Clerk webhooks moved to the private Control Plane; only Slack interactivity stays here.
@RestController
public class WebhooksController {

  /// The Slack app's Interactivity Request URL. Our Slack buttons are only links, but Slack posts each click here
  /// and warns on the button without a 2xx, so every click is acked unread, with no signature check.
  @PostMapping("/webhooks/slack")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void ackSlackClick() {
  }
}
