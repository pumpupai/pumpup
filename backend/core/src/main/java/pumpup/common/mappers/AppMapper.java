package pumpup.common.mappers;

import module java.base;

import org.mapstruct.Mapper;
import org.springframework.security.core.GrantedAuthority;

//import com.pumpup.backend.controller.UserController.UserDTO;

/// The app's MapStruct mapper — shared conversions with no single-entity mapper of their own.
@Mapper(componentModel = "spring")
public interface AppMapper {
  // User mapping
  //  @Mapping(target = "roles", source = "authorities")
  //  UserDTO toUserDTO(CustomUserDetails userDetails);

  //  // Product mapping
  //  ProductDTO toProductDTO(Product product);
  //
  //  // Order mapping
  //  OrderDTO toOrderDTO(Order order);

  /// Authority names off a principal's granted-authority collection.
  default List<String> authoritiesToRoles(Collection<? extends GrantedAuthority> authorities) {
    return authorities.stream()
        .map(GrantedAuthority::getAuthority)
        .toList();
  }
}
