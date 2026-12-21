package pumpup.infra.config.components;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import pumpup.infra.config.AppConfig.FeBuildVersion;

/// Stamps `X-FE-Build-Hash` on every `/rpc/**` response. FE compares and surfaces a soft refresh banner on drift.
@Slf4j
@RequiredArgsConstructor
@Component
public class BuildVersionInterceptor implements HandlerInterceptor {
  private static final String FE_BUILD_HASH_HEADER = "X-FE-Build-Hash";

  private final FeBuildVersion feBuildVersion;

  /// Never blocks: always returns `true`, so the header write never gates the underlying handler.
  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
    response.setHeader(FE_BUILD_HASH_HEADER, feBuildVersion.hash());
    return true;
  }
}
