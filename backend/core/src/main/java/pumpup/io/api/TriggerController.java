package pumpup.io.api;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import pumpup.core.hitl.WebhookTriggerService;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;

/// The agent webhook URL `<backendDomain>/api/webhooks/trigger/<agentId>/<token>`.
@RequiredArgsConstructor
@RestController
public class TriggerController {

  private final WebhookTriggerService webhookTriggerService;

  /// `POST` any JSON object — it becomes the run's input data. A repeated event id returns the run it already
  /// created (same 201).
  @PostMapping("/api/webhooks/trigger/{agentId}/{token}")
  @ResponseStatus(HttpStatus.CREATED)
  public IdWrapper createRun(@PathVariable ObjectId agentId, @PathVariable UUID token,
      @RequestHeader HttpHeaders headers, @RequestBody byte[] body) {
    // the body stays raw bytes: an HMAC is over them exactly
    var run = webhookTriggerService.createRun(agentId, token, headers, body);
    return new IdWrapper(run.id());
  }
}
