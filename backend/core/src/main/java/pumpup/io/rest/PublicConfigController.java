package pumpup.io.rest;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import pumpup.io.rest.PublicConfigProvider.PublicConfig;

/// Unauthenticated runtime config endpoint read by the SPA before initializing auth.
@RestController
@RequiredArgsConstructor
public class PublicConfigController {
  private final PublicConfigProvider provider;

  /// `GET /public/config.json` — never cached, so target or feature flag changes apply immediately.
  @GetMapping(value = "/public/config.json", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<PublicConfig> config() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(provider.get());
  }
}
