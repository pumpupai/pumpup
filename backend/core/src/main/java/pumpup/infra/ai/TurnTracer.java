package pumpup.infra.ai;

import org.springframework.ai.chat.model.ChatResponse;

import pumpup.infra.ai.Turns.Turn;

/// Records a finished model turn as a trace.
public interface TurnTracer {

  /// Closes the turn's trace with its total time and the model's last response.
  void captureTurn(Turn turn, long ms, ChatResponse chat);
}
