package arch.server;

import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Fired on the main thread after persistence. Contains no coordinates, seed or player UUID. */
public final class IslandNewsEvent extends Event {
  public enum Kind {
    FOUNDED,
    ARRIVAL,
    RESIDENT,
    RENAMED
  }

  public record Story(
      Kind kind,
      UUID island,
      String name,
      String owner,
      String player,
      int size,
      int area,
      int minHeight,
      int maxHeight,
      int residents,
      String chart) {}

  private static final HandlerList HANDLERS = new HandlerList();
  private final Story story;

  IslandNewsEvent(Story story) {
    this.story = story;
  }

  public Story story() {
    return story;
  }

  public HandlerList getHandlers() {
    return HANDLERS;
  }

  public static HandlerList getHandlerList() {
    return HANDLERS;
  }
}
