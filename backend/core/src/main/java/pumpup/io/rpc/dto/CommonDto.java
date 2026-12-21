package pumpup.io.rpc.dto;

import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;

import pumpup.domain.auth.User;

/// DTOs shared across RPC prefixes rather than owned by one procedure family. [IdWrapper] and [Unit] are common
/// RPC envelopes compiled into the FE client by `jrpc-codegen`; [AuthDTO] instead serves the plain REST
/// auth-bootstrap endpoint (`RootAPIController`, outside the RPC surface).
public final class CommonDto {
  private CommonDto() {
  }

  /// [User] + tenant identity for the FE session bootstrap.
  public record AuthDTO(AuthUser user,
      AuthTenant tenant) {

    /// WhatsApp vs RCS message channel — declared but not yet wired to any field or call site.
    public enum MessagingType {
      WHATSAPP,
      RCS
    }

    /// Compact [User] projection for the FE session.
    public record AuthUser(
        ObjectId id,
        String fullName,
        @Nullable String shortName,
        @Nullable String email,
        Boolean isActive,
        Boolean hasOnboarded,
        String timezone,
        String locale,
        User.UserSettings userSettings) {
    }

    /// Tenant identity for the FE session — name and id only.
    public record AuthTenant(String name, ObjectId id) {
    }
  }

  /// Shared single-id envelope for get-by-id procedure inputs and id-returning mutation results —
  /// saves a bespoke one-field record per procedure.
  public record IdWrapper(ObjectId id) {
  }

  /// Shared empty sentinel for procedures that take no input or return no result — saves a bespoke
  /// empty record per procedure.
  public record Unit() {
  }

  /// A URL for the browser: a redirect target (billing portal, provider consent) or an iframe `src`.
  public record UrlResp(String url) {
  }
}
