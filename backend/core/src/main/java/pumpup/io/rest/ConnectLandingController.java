package pumpup.io.rest;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import pumpup.infra.config.components.EnvService;

/// Lands the browser in the SPA after an MCP consent. Spring's grant filter sends both outcomes to the bare
/// redirect URI — `?error=<code>` on a denied consent — so this is the only page on that path.
@RestController
@RequiredArgsConstructor
public class ConnectLandingController {

  private final EnvService envService;

  @GetMapping("/authorize/oauth2/code/*")
  public ResponseEntity<Void> land(
      @RequestParam(name = OAuth2ParameterNames.ERROR, required = false) @Nullable String error) {
    var landing = UriComponentsBuilder.fromUriString(envService.getAppDomain())
        .path("/connect/done")
        .queryParamIfPresent(OAuth2ParameterNames.ERROR, Optional.ofNullable(error))
        .build().toUri();
    return ResponseEntity.status(HttpStatus.FOUND).location(landing).build();
  }
}
