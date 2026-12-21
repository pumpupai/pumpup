package pumpup.oss.auth;

import module java.base;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import pumpup.common.auth.Role;
import pumpup.oss.config.OssUsersProps.UserEntry;

/// Authenticates OSS users against `users.yaml` and returns a self-issued HS256 Bearer JWT.
@RestController
@RequiredArgsConstructor
public class PasswordAuthController {

  /// Stand-in for an unknown email: a cost-12 hash of a discarded random password, so it never matches.
  private static final UserEntry NO_USER = new UserEntry("",
      "$2y$12$V3wS6r8DY7WCcMJ9V.95Mema8FohJURibujqrpDGXcnJpDQ0rTQX6", Role.MEMBER, null);

  private final OssUsersStore usersStore;
  private final OssJwtService jwtService;
  private final PasswordEncoder passwordEncoder;

  /// Login credentials submitted by the OSS SPA.
  ///
  /// @param email User email matching an entry in `users.yaml`.
  /// @param password Plaintext password verified against the stored bcrypt hash.
  public record LoginRequest(@NotBlank String email, @NotBlank String password) {
  }

  /// Signed HS256 Bearer JWT returned on successful login.
  ///
  /// @param token Compact JWS token used in `Authorization: Bearer <token>`.
  public record LoginResponse(String token) {
  }

  /// `POST /public/auth/login` — verifies email + bcrypt password and issues a session JWT.
  @PostMapping(value = "/public/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
    var user = usersStore.findByEmail(req.email())
        // Unknown email still runs bcrypt, so timing can't tell it from a wrong password
        .or(() -> Optional.of(NO_USER))
        .filter(u -> passwordEncoder.matches(req.password(), u.password()))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password"));
    var token = jwtService.issueToken(user);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new LoginResponse(token));
  }
}
