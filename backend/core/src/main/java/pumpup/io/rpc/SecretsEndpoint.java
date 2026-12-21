package pumpup.io.rpc;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.core.integration.SecretService;
import pumpup.domain.auth.AuthService;
import pumpup.common.auth.Role;
import pumpup.domain.integration.Secret;
import pumpup.infra.auth.RequiresRole;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.RpcDtoMapper;
import pumpup.io.rpc.dto.SecretDto.SecretCreateInput;
import pumpup.io.rpc.dto.SecretDto.SecretListResult;
import pumpup.io.rpc.dto.SecretDto.SecretRotateInput;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `secrets.*` — the settings page's secrets: the list of names, and the write-only edits.
@Service
@RpcEndpoint(prefix = "secrets", surface = "spa")
@RequiredArgsConstructor
public class SecretsEndpoint implements RpcBean {

  private final SecretService secretService;
  private final AuthService authService;
  private final RpcDtoMapper mapper;

  /// `secrets.list` — the tenant's secret names with who last set each. Query, no role gate.
  @Query
  public SecretListResult list(Unit in) {
    var secrets = secretService.list();
    var ids = secrets.stream().map(Secret::updatedBy).distinct().toList();
    var names = authService.findDisplayNames(ids);
    var items = secrets.stream()
        .map(s -> mapper.toSecretRow(s, names.get(s.updatedBy())))
        .toList();
    return new SecretListResult(items);
  }

  /// `secrets.create` — a new secret; 409 on a name already in use. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public IdWrapper create(SecretCreateInput in) {
    var secret = secretService.create(in.name(), in.value());
    return new IdWrapper(secret.id());
  }

  /// `secrets.rotate` — replaces the value. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public IdWrapper rotate(SecretRotateInput in) {
    secretService.rotate(in.id(), in.value());
    return new IdWrapper(in.id());
  }

  /// `secrets.delete` — hard delete. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public IdWrapper delete(IdWrapper in) {
    secretService.delete(in.id());
    return in;
  }
}
