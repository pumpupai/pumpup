package pumpup.infra.config.components;

import lombok.extern.slf4j.Slf4j;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import pumpup.infra.config.AppConfig.ApiVersion;

/// Observes header-less `/api/**` calls — the version header is optional (absent → served as latest);
/// supported-version validation stays the framework's job at mapping time (stale → 426).
@Component
@Slf4j
public class ApiVersionInterceptor implements HandlerInterceptor {

  /// Logs a controller call missing the version header; non-controller handlers (static resources) are ignored.
  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (handler instanceof HandlerMethod && request.getHeader(ApiVersion.HEADER) == null) {
      // uncomment to reject instead of serving latest
      // throw new ValidationException("%s header required".formatted(ApiVersion.HEADER));
      log.debug("{} absent on {} — serving latest", ApiVersion.HEADER, request.getRequestURI());
    }
    return true;
  }
}
