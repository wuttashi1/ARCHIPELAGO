package arch.addons;

import arch.CoastChart;
import arch.server.Archipelago;
import arch.server.IslandNewsEvent;
import arch.server.IslandNewsEvent.Story;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.bukkit.event.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class IslandPost extends JavaPlugin implements Listener {
  private final Map<String, Long> cooldowns = new LinkedHashMap<>();
  private Archipelago arch;
  private HarbourRadio radio;

  public void onEnable() {
    saveDefaultConfig();
    arch = JavaPlugin.getPlugin(Archipelago.class);
    radio = JavaPlugin.getPlugin(HarbourRadio.class);
    getServer().getPluginManager().registerEvents(this, this);
  }

  @EventHandler
  public void news(IslandNewsEvent event) {
    Story s = event.story();
    String k = s.kind().name().toLowerCase(Locale.ROOT);
    if (!getConfig().getBoolean(k, true) || !arch.isPublicIsland(s.island())) return;
    String key = k + "/" + s.island() + (k.equals("resident") ? "/" + s.player() : "");
    long now = System.currentTimeMillis();
    if (cooldowns.getOrDefault(key, 0L) > now) return;
    int minutes =
        switch (s.kind()) {
          case RENAMED -> getConfig().getInt("rename-cooldown-minutes", 30);
          case RESIDENT -> getConfig().getInt("resident-cooldown-minutes", 1440);
          default -> 1440;
        };
    boolean chart = getConfig().getBoolean("chart", true);
    if (radio.enqueue(() -> isEnabled() && arch.isPublicIsland(s.island()), () -> card(s, chart))) {
      cooldowns.put(key, now + 60000L * Math.clamp(minutes, 1, 10080));
      if (cooldowns.size() > 8192) cooldowns.remove(cooldowns.keySet().iterator().next());
    }
  }

  static HarbourRadio.Card card(Story s, boolean chart) {
    String name = RadioWire.safe(s.name(), 40);
    String player = RadioWire.safe(s.player(), 32);
    String owner = RadioWire.safe(s.owner(), 32);
    return switch (s.kind()) {
      case FOUNDED ->
          new HarbourRadio.Card(
              "Новый остров  ·  " + name,
              "**"
                  + owner
                  + "** основал поселение.\n\n**Участок**　"
                  + s.size()
                  + " × "
                  + s.size()
                  + "\n**Суша**　"
                  + String.format(Locale.FRANCE, "%,d", s.area())
                  + " м²  ·  "
                  + Math.round(100.0 * s.area() / s.size() / s.size())
                  + "%\n**Высоты**　Y "
                  + s.minHeight()
                  + "–"
                  + s.maxHeight()
                  + "\n\nВ игре  ·  `/island find "
                  + owner
                  + "`",
              0x4bd4bd,
              chart ? map(s.chart()) : null);
      case ARRIVAL ->
          new HarbourRadio.Card(
              "Первая высадка",
              "**" + player + "** впервые добрался до острова **" + name + "**.",
              0xffc777,
              null);
      case RESIDENT ->
          new HarbourRadio.Card(
              "Новый житель  ·  " + name,
              "**"
                  + player
                  + "** присоединился к поселению **"
                  + owner
                  + "**.\nЖителей вместе с создателем  ·  "
                  + (s.residents() + 1),
              0x6ab7eb,
              null);
      case RENAMED ->
          new HarbourRadio.Card(
              "Изменения на карте",
              "Остров игрока **" + owner + "** теперь называется **" + name + "**.",
              0xae9bf0,
              null);
    };
  }

  static byte[] map(String chart) {
    try {
      int[] src = CoastChart.render(chart);
      int n = CoastChart.SIZE;
      var image = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
      for (int y = 0; y < n; y++)
        for (int x = 0; x < n; x++) {
          int color = src[y * n + x], a = color >>> 24;
          int grid = (x % 34 == 0 || y % 34 == 0) ? 7 : 0;
          int r = ((color >> 16 & 255) * a + (9 + grid) * (255 - a)) / 255;
          int g = ((color >> 8 & 255) * a + (53 + grid - y * 14 / n) * (255 - a)) / 255;
          int b = ((color & 255) * a + (75 + grid - y * 14 / n) * (255 - a)) / 255;
          image.setRGB(x, y, r << 16 | g << 8 | b);
        }
      var out = new ByteArrayOutputStream();
      return ImageIO.write(image, "png", out) ? out.toByteArray() : null;
    } catch (IOException | RuntimeException invalid) {
      return null;
    }
  }
}
