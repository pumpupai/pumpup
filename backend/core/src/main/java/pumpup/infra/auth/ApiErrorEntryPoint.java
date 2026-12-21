package pumpup.infra.auth;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.ObjectMapper;

import pumpup.common.exceptions.Exceptions.ApiError;

/// Answers an authentication failure with a 401 and a structured [ApiError] JSON body, plus a
/// `WWW-Authenticate` challenge when one is given.
@RequiredArgsConstructor
public final class ApiErrorEntryPoint implements AuthenticationEntryPoint {

  private final ObjectMapper objectMapper;
  private final Function<AuthenticationException, String> mkMessage;
  private final @Nullable String challenge;

  @Override
  public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException ex)
      throws IOException {
    res.setStatus(HttpStatus.UNAUTHORIZED.value());
    if (challenge != null)
      res.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
    res.setContentType(MediaType.APPLICATION_JSON_VALUE);
    var body = new ApiError("unauthorized", mkMessage.apply(ex));
    res.getWriter().write(objectMapper.writeValueAsString(body));
  }
}
