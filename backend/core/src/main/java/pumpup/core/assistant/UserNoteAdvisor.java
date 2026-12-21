package pumpup.core.assistant;

import module java.base;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.core.Ordered;

import pumpup.infra.ai.MongoSessionRepository;

/// Notes for the model on each assistant user message: a `[From: …]` line naming its sender, as several people share
/// the chat, and an `[Attached: …]` line naming its attachments, as Gemini gets a media part without its name. Past
/// the session (+1000), so the stored text stays as typed.
public final class UserNoteAdvisor implements CallAdvisor {

  @Override
  public String getName() {
    return "userNote";
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1050;
  }

  /// The request with the notes on every user message, the replayed ones included.
  @Override
  public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    final var messages1 = request.prompt().getInstructions().stream()
        .map(m -> m instanceof UserMessage u ? mkNoted(u) : m)
        .toList();
    var prompt1 = request.prompt().mutate().messages(messages1).build();
    var request1 = request.mutate().prompt(prompt1).build();
    return chain.nextCall(request1);
  }

  /// `user` with a line naming its sender, when it has one, and a line naming its attachments (the media with an
  /// upload id) and their ids, when it has any.
  private static UserMessage mkNoted(UserMessage user) {
    var text = Objects.requireNonNullElse(user.getText(), "");
    var from = switch (user.getMetadata().get(MongoSessionRepository.AUTHOR_NAME)) {
      case String name -> "[From: %s]\n\n".formatted(name);
      case null, default -> "";
    };
    var names = user.getMedia().stream()
        .filter(m -> m.getId() != null)
        .map(m -> "%s (id %s)".formatted(m.getName(), m.getId()))
        .toList();
    var attached = names.isEmpty() ? "" : "\n\n[Attached: %s]".formatted(String.join(", ", names));
    return user.mutate().text("%s%s%s".formatted(from, text, attached)).build();
  }
}
