package pumpup.io.api.misc;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import pumpup.infra.auth.PUPrincipal;
import pumpup.io.rpc.dto.CommonDto.AuthDTO;
import pumpup.io.rpc.dto.DtoService;

/// Authenticated REST endpoint kept outside the RPC surface (auth bootstrap) — serves `/web/auth/user`,
/// not `/api/**` (unserved; that's a separate, still-unwired agent API surface).
@Slf4j
@RequiredArgsConstructor
@RestController
public class RootAPIController {
  private final DtoService dtoService;

  /// The current principal's auth/session bootstrap payload — the SPA's first authenticated call after sign-in.
  @GetMapping("/web/auth/user")
  public AuthDTO getUser(@AuthenticationPrincipal PUPrincipal user) {
    log.info("Getting current user details for {} at {}", user.getName(), user.tenantId());
    return dtoService.getAuthDTO();
  }
}
