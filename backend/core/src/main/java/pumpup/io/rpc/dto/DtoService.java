package pumpup.io.rpc.dto;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import pumpup.infra.auth.CurrentUserService;

/// Assembles read DTOs that need more than one entity, at the IO boundary — lives in `io.rpc.dto` rather than
/// `domain.*` so the io→domain dependency direction stays clean (domain never imports io). Sibling to [RpcDtoMapper].
@Component
@RequiredArgsConstructor
public class DtoService {
  private final CurrentUserService currentUserService;
  private final RpcDtoMapper rpcDtoMapper;

  /// Current caller's user + tenant, for the FE session bootstrap ([CommonDto.AuthDTO]).
  public CommonDto.AuthDTO getAuthDTO() {
    return rpcDtoMapper.toAuthDTO(currentUserService.getUser(), currentUserService.getTenant());
  }

}
