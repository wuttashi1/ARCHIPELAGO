package arch.addons;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.event.*;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Single-channel transport. No bot presence, command registration or gateway session. */
public final class HarbourRadio extends JavaPlugin implements Listener {
  public record Card(String title, String text, int color, byte[] png) {}

  private record Pending(
      BooleanSupplier valid, Supplier<Card> render, String nonce, long deadline) {}

  private final Queue<Pending> news = new ArrayBlockingQueue<>(128),
      chat = new ArrayBlockingQueue<>(60);
  private final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().daemon().name("Archipelago Discord").factory());
  private HttpClient client;
  private String channel, guild, token, own;
  private volatile String status = "CONNECTING";
  private volatile boolean busy, stopped;
  private boolean inbound, outbound, mentions;
  private int interval;
  private volatile long nextPoll, retryAt;
  private volatile long cursor;
  private int attempts;
  private volatile int sent, received;
  private volatile Set<UUID> online = Set.of();

  @Override
  public void onEnable() {
    saveDefaultConfig();
    var cfg = getConfig();
    channel = cfg.getString("channel", "");
    guild = cfg.getString("guild", "");
    inbound = cfg.getBoolean("discord-to-minecraft", true);
    outbound = cfg.getBoolean("minecraft-to-discord", true);
    mentions = cfg.getBoolean("require-mention", true);
    interval = Math.clamp(cfg.getInt("poll-seconds", 4), 3, 60) * 1000;
    try {
      String env = System.getenv("ARCHIPELAGO_DISCORD_TOKEN");
      if (env != null && !env.isBlank()) token = env.strip();
      else {
        Path p = Path.of(cfg.getString("token-file", ""));
        if (!p.isAbsolute() || !Files.isRegularFile(p) || Files.size(p) > 512)
          throw new IllegalArgumentException();
        token = Files.readString(p).strip();
      }
      if (!token.matches("[\\w.-]{40,200}")
          || !channel.matches("[0-9]{17,20}")
          || !guild.matches("[0-9]{17,20}")) throw new IllegalArgumentException();
    } catch (Exception invalid) {
      stopped = true;
      status = "CONFIG";
      getLogger()
          .warning(
              "Set a readable token-file or ARCHIPELAGO_DISCORD_TOKEN, channel and guild. Radio"
                  + " inactive.");
      return;
    }
    client =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    getServer().getPluginManager().registerEvents(this, this);
    getServer().getScheduler().runTaskTimer(this, this::tick, 1, 5);
  }

  @Override
  public void onDisable() {
    stopped = true;
    worker.shutdownNow();
    if (client != null) client.shutdownNow();
    token = null;
  }

  private Pending make(BooleanSupplier valid, Supplier<Card> render, long ttl) {
    return new Pending(
        valid,
        render,
        UUID.randomUUID().toString().replace("-", "").substring(0, 24),
        System.currentTimeMillis() + ttl);
  }

  public boolean enqueue(BooleanSupplier valid, Supplier<Card> render) {
    if (stopped) return false;
    boolean ok = news.offer(make(valid, render, 600000));
    if (!ok) getLogger().warning("Island news queue full");
    return ok;
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void publicChat(AsyncPlayerChatEvent e) {
    if (stopped || !outbound || e.getMessage().stripLeading().startsWith("/")) return;
    Set<UUID> audience = online;
    if (audience.isEmpty() || !audience.contains(e.getPlayer().getUniqueId())) return;
    var recipients =
        e.getRecipients().stream()
            .map(p -> p.getUniqueId())
            .collect(java.util.stream.Collectors.toSet());
    if (!recipients.containsAll(audience)) return;
    String body = RadioWire.safe(e.getMessage(), 400);
    if (body.isBlank()) return;
    String line = "**" + RadioWire.safe(e.getPlayer().getName(), 32) + "**  ›  " + body;
    chat.offer(make(() -> true, () -> new Card("", line, 0, null), 30000));
  }

  @Override
  public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
    sender.sendMessage(
        "HarbourRadio · "
            + status
            + " · channel="
            + channel
            + " · out="
            + sent
            + " in="
            + received
            + " queue="
            + (news.size() + chat.size()));
    return true;
  }

  private static long nowId() {
    return (System.currentTimeMillis() - 1420070400000L) << 22;
  }

  private void tick() {
    var players = Bukkit.getOnlinePlayers();
    if (players.size() != online.size()
        || players.stream().anyMatch(p -> !online.contains(p.getUniqueId()))) {
      if (online.isEmpty() && !players.isEmpty()) cursor = nowId();
      online =
          players.stream()
              .map(p -> p.getUniqueId())
              .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    long now = System.currentTimeMillis();
    if (stopped || busy || now < retryAt) return;
    Queue<Pending> q = news.isEmpty() ? chat : news;
    while (q.peek() != null && (now >= q.peek().deadline || !q.peek().valid.getAsBoolean()))
      q.poll();
    boolean poll = inbound && !online.isEmpty() && now >= nextPoll;
    if (own != null && q.isEmpty() && !poll) return;
    Pending task = q.peek();
    boolean init = own == null;
    busy = true;
    worker.execute(
        () -> {
          try {
            if (init) connect();
            else if (poll) {
              nextPoll = System.currentTimeMillis() + interval;
              receive();
            } else {
              var data = RadioWire.payload(task.render.get(), task.nonce);
              request("channels/" + channel + "/messages", data);
              q.remove(task);
              sent++;
            }
            attempts = 0;
            status = "READY";
          } catch (Exception ex) {
            if (!init && !poll && task != null && ex instanceof InvalidPayload) q.remove(task);
            if (!stopped) {
              status =
                  ex instanceof HttpFailure f ? "HTTP " + f.code : ex.getClass().getSimpleName();
              long delay =
                  ex instanceof HttpFailure f && f.code == 429
                      ? f.waitMillis
                      : Math.min(120000, 2000L << Math.min(6, attempts));
              retryAt = System.currentTimeMillis() + delay;
              if (attempts++ % 5 == 0)
                getLogger().warning("Discord " + status + " · retry in " + delay + " ms");
            }
          } finally {
            busy = false;
          }
        });
  }

  private static class InvalidPayload extends Exception {}

  private static class HttpFailure extends Exception {
    final int code;
    final long waitMillis;

    HttpFailure(int c, long ms) {
      code = c;
      waitMillis = ms;
    }
  }

  private String request(String path, RadioWire.Data data) throws Exception {
    var req =
        HttpRequest.newBuilder(URI.create("https://discord.com/api/v10/" + path))
            .timeout(Duration.ofSeconds(12))
            .header("Authorization", "Bot " + token)
            .header(
                "User-Agent",
                "DiscordBot (https://discord.com/developers/docs, 1.0) HarbourRadio/0.3.0");
    if (data != null)
      req.header("Content-Type", data.mime())
          .POST(HttpRequest.BodyPublishers.ofByteArray(data.body()));
    var response =
        client.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    int code = response.statusCode();
    if (code >= 200 && code < 300) return response.body();
    if (code == 400 && data != null) throw new InvalidPayload();
    long wait = 5000;
    if (code == 429) {
      try {
        wait =
            Math.max(
                1000,
                (long)
                        (JsonParser.parseString(response.body())
                                .getAsJsonObject()
                                .get("retry_after")
                                .getAsDouble()
                            * 1000)
                    + 500);
      } catch (RuntimeException ignored) {
      }
    }
    throw new HttpFailure(code, wait);
  }

  private void connect() throws Exception {
    var me = JsonParser.parseString(request("users/@me", null)).getAsJsonObject();
    var target = JsonParser.parseString(request("channels/" + channel, null)).getAsJsonObject();
    if (!me.get("bot").getAsBoolean()
        || !guild.equals(target.get("guild_id").getAsString())
        || target.get("type").getAsInt() != 0
        || !channel.equals(target.get("id").getAsString())) throw new IllegalStateException();
    if (inbound) request("channels/" + channel + "/messages?limit=1&after=" + nowId(), null);
    own = me.get("id").getAsString();
    getLogger()
        .info(
            "Discord READY · channel="
                + channel
                + " · inbound="
                + (inbound ? (mentions ? "mentions" : "chat") : "off")
                + " · outbound="
                + outbound);
  }

  private void receive() throws Exception {
    long after = cursor;
    var batch =
        JsonParser.parseString(
                request("channels/" + channel + "/messages?limit=50&after=" + after, null))
            .getAsJsonArray();
    var ordered = new TreeMap<Long, JsonObject>();
    for (var value : batch) {
      var m = value.getAsJsonObject();
      long id = m.get("id").getAsLong();
      if (id > after) ordered.put(id, m);
    }
    int count = 0;
    for (var entry : ordered.entrySet()) {
      if (cursor != after) return;
      cursor = after = entry.getKey();
      String line = RadioWire.incoming(entry.getValue(), channel, own, mentions);
      if (line.isEmpty() || ++count > 8) continue;
      if (!stopped)
        getServer()
            .getScheduler()
            .runTask(
                this,
                () -> {
                  for (var p : Bukkit.getOnlinePlayers()) p.sendMessage(line);
                  received++;
                });
    }
  }
}
