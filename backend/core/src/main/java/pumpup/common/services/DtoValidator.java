package pumpup.common.services;

import module java.base;
import lombok.RequiredArgsConstructor;

import jakarta.validation.Validator;

import org.springframework.stereotype.Component;

import pumpup.common.exceptions.Exceptions.ValidationException;

/// Applies Jakarta Bean Validation to DTOs invoked outside framework-managed request boundaries.
@Component
@RequiredArgsConstructor
public class DtoValidator {

  private final Validator validator;

  /// Reject an invalid DTO with the app's transport-neutral validation exception.
  public void validate(Object dto) {
    var violations = validator.validate(dto);
    if (violations.isEmpty())
      return;
    var message = violations.stream()
        .map(violation -> "%s %s".formatted(violation.getPropertyPath(), violation.getMessage()))
        .sorted()
        .collect(Collectors.joining(", "));
    throw new ValidationException(message);
  }
}
