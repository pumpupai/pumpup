package pumpup.core.agent.tools;

import module java.base;

/// Internal extension hook for contributing additional `@Tool`-annotated objects to hosted agent and assistant turns.
@FunctionalInterface
public interface AgentToolProvider {

  /// `@Tool`-annotated objects to register on each turn.
  List<Object> tools();
}
