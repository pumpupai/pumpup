package pumpup.oss;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import pumpup.infra.ai.TurnTracer;
import pumpup.infra.ai.Turns.Turn;

@Service
public class NoOpTurnTracer implements TurnTracer {

  @Override
  public void captureTurn(Turn turn, long ms, ChatResponse chat) {
  }
}
