package arch.server;

import java.util.*;

/** Only positive exceptions on the current starter island. Never global permissions. */
final class StarterAccess {
  static final String BUILDERS = "starter-island.builders";
  static final String EXTRA = "starter-island.access";
  static final List<String> RIGHTS =
      List.of("build", "containers", "entities", "transport", "fishing");

  static boolean matches(String entry, UUID id, String name) {
    return entry.equalsIgnoreCase(id.toString()) || name != null && entry.equalsIgnoreCase(name);
  }

  static List<String> builders(List<String> previous, UUID id, String name, boolean on) {
    var result = new ArrayList<>(previous);
    result.removeIf(entry -> matches(entry, id, name));
    if (on) result.add(id.toString());
    return result;
  }

  static boolean allows(String action, boolean builder, Collection<String> extra) {
    return switch (action) {
      case "break", "place", "waterBuild", "switches" -> builder;
      case "containers", "entities", "transport", "fishing" -> extra.contains(action);
      default -> false;
    };
  }

  static String time(long seconds) {
    return seconds / 3600 + " ч " + seconds / 60 % 60 + " мин";
  }

  static boolean earned(long seconds, int hours) {
    return seconds >= hours * 3600L;
  }
}
