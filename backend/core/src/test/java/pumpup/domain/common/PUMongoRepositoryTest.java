package pumpup.domain.common;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.domain.data.FormRepository;
import pumpup.domain.integration.McpConnectionRepository;

import static org.junit.jupiter.api.Assertions.*;

class PUMongoRepositoryTest extends BaseIntegrationTest {

  @Autowired
  FormRepository formRepository;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;

  /// The 404 names the repository's entity type, read through the Spring Data proxy.
  @Test
  void findByIdThrowNamesTheEntity() {
    var id = new ObjectId();
    var form = assertThrows(ResourceNotFoundException.class, () -> formRepository.findByIdThrow(id));
    assertEquals("Unknown Form: %s".formatted(id), form.getMessage());
    var connection = assertThrows(ResourceNotFoundException.class, () -> mcpConnectionRepository.findByIdThrow(id));
    assertEquals("Unknown McpConnection: %s".formatted(id), connection.getMessage());
  }
}
