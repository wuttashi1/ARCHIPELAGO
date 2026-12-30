package arch.client;

import arch.*;
import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.*;
import net.minecraft.network.*;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

final class Link {
  record Packet(Wire data) implements CustomPacketPayload {
    static final Type<Packet> TYPE = new Type<>(Identifier.parse(Wire.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, Packet> CODEC =
        StreamCodec.of(
            (buf, p) -> buf.writeBytes(p.data.bytes()),
            buf -> {
              if (buf.readableBytes() > Wire.MAX) throw new IllegalArgumentException();
              byte[] raw = new byte[buf.readableBytes()];
              buf.readBytes(raw);
              try {
                return new Packet(Wire.decode(raw));
              } catch (Exception e) {
                return new Packet(Wire.request("ERROR", "INCOMPATIBLE"));
              }
            });

    public Type<Packet> type() {
      return TYPE;
    }
  }

  static String server = "", status = "", notice = "", job = "", token = "", hash = "";
  static boolean regenerate,
      direct,
      structures,
      dockSupported,
      natural,
      directoryUI,
      admin,
      starter,
      prepare,
      landing;
  static String sizes = "";
  static List<String> trip = List.of();

  static UUID query(String op, String... args) {
    out.removeIf(w -> w.op().equals(op));
    var w = Wire.request(op, args);
    if (online() && out.size() < 190) {
      out.add(w);
      if (op.equals("MENU_ACTION")) {
        inputRequest = args[2].equals("L") ? w.id() : null;
        inputUntil = System.nanoTime() + 10_000_000_000L;
      }
    }
    return w.id();
  }

  static List<String> rows = List.of(),
      details = List.of(),
      notes = List.of(),
      editions = List.of();
  static final Queue<Wire> out = new ArrayDeque<>();
  static int hello;
  static UUID handshake, inputRequest;
  static long inputUntil;
  static int incoming;
  static long window;

  static boolean accept(Wire w) {
    long now = System.nanoTime();
    if (now - window >= 1_000_000_000L) {
      window = now;
      incoming = 0;
    }
    if (++incoming > 96) return false;
    if (w.op().equals("HELLO")) return !online() && w.id().equals(handshake);
    return online();
  }

  static boolean online() {
    return !server.isEmpty();
  }

  static void send(String op, String... fields) {
    if (!online() && !op.equals("HELLO")) return;
    if (out.size() < 200) {
      var request = Wire.request(op, fields);
      if (op.equals("HELLO")) handshake = request.id();
      out.add(request);
    }
  }

  static void closePage(UUID token) {
    // Send before the next vanilla command can replace this page.
    if (online() && ClientPlayNetworking.canSend(Packet.TYPE))
      ClientPlayNetworking.send(
          new Packet(Wire.request("MENU_ACTION", token.toString(), "-1", "CLOSE", "")));
  }

  static void tick() {
    if (hello > 0 && --hello % 40 == 0 && !online() && ClientPlayNetworking.canSend(Packet.TYPE))
      send("HELLO", "ATLAS4", "DOCK7", "PLAYERS1", Library.fabricMenu ? "FABRIC" : "INVENTORY");
    if (!out.isEmpty() && ClientPlayNetworking.canSend(Packet.TYPE))
      ClientPlayNetworking.send(new Packet(out.remove()));
  }

  static void validateRow(String row) {
    var a = Panel.split(row);
    if (a.length != 18
        || Base64.getDecoder().decode(a[17]).length != 32
        || !UUID.fromString(a[0]).toString().equals(a[0])
        || Integer.parseInt(a[3]) < 1
        || Integer.parseInt(a[3]) > 2000
        || a[1].length() > 40) throw new IllegalArgumentException();
    for (int i : new int[] {4, 5})
      if (!a[i].equals("?")
          && (Long.parseLong(a[i]) < -30000000 || Long.parseLong(a[i]) > 30000000))
        throw new IllegalArgumentException();
    Long.parseLong(a[10]);
  }

  static void init() {
    PayloadTypeRegistry.clientboundPlay().register(Packet.TYPE, Packet.CODEC);
    PayloadTypeRegistry.serverboundPlay().register(Packet.TYPE, Packet.CODEC);
    ClientPlayConnectionEvents.JOIN.register(
        (handler, sender, mc) -> {
          if (!mc.isLocalServer()) hello = 161;
        });
    ClientPlayConnectionEvents.DISCONNECT.register(
        (handler, mc) -> {
          hello = 0;
          handshake = inputRequest = null;
          incoming = 0;
          out.clear();
          server = status = notice = job = token = hash = "";
          regenerate =
              direct =
                  structures =
                      directoryUI =
                          dockSupported = natural = starter = admin = prepare = landing = false;
          trip = List.of();
          Charts.clear();
          rows = details = notes = editions = List.of();
        });
    ClientPlayNetworking.registerGlobalReceiver(
        Packet.TYPE,
        (packet, ctx) -> {
          Wire w = packet.data;
          if (!accept(w)) return;
          if (w.id().equals(inputRequest)) inputRequest = null;
          try {
            if (Boolean.getBoolean("arch.nettest"))
              System.out.println(
                  "ARCH-NET "
                      + w.op()
                      + " "
                      + (w.op().equals("CLAIM_PREPARE") ? "prepared" : w.fields()));
            switch (w.op()) {
              case "MENU_PAGE", "MENU_INPUT" -> {
                var mc = Minecraft.getInstance();
                if (!dockSupported || !Library.fabricMenu || mc.player == null) return;
                // Bukkit can close the previous screen before the question arrives.
                if (w.op().equals("MENU_INPUT")
                    && (inputRequest == null || System.nanoTime() > inputUntil)) return;
                inputRequest = null;
                var next = new DockScreen(w);
                if (mc.gui.screen() instanceof DockScreen prev
                    && !prev.question
                    && !next.question
                    && prev.getTitle().equals(next.getTitle())) next.page = prev.page;
                mc.gui.setScreen(next);
                return;
              }
              case "MENU_MODE" -> {
                return;
              }
              case "MENU_ACTION" -> {
                if (Minecraft.getInstance().gui.screen() instanceof DockScreen d
                    && w.id().equals(d.pending)) Minecraft.getInstance().gui.setScreen(null);
                return;
              }
              case "OPEN_SCREEN" -> {
                if (!online()) return;
                var mc = Minecraft.getInstance();
                var panel = new Panel(null);
                mc.gui.setScreen(panel);
                switch (w.get(0)) {
                  case "atlas" -> panel.go(Panel.Tab.NEW);
                  case "projects" -> panel.deck();
                  case "map" -> panel.catalog(true);
                }
                return;
              }
              case "HELLO" -> {
                if (!w.get(1).equals("2") || !w.get(3).contains("SURVEY"))
                  throw new IllegalArgumentException();
                server = UUID.fromString(w.get(0)).toString();
                dockSupported = w.get(3).contains(" DOCK7");
                natural = w.get(3).contains(" NATURAL");
                directoryUI = w.get(3).contains(" PLAYERS1");
                admin = w.get(3).contains(" ADMIN");
                starter = w.get(3).contains("STARTER");
                prepare = w.get(3).contains("PREPARE");
                structures = w.get(3).contains("STRUCTURES3");
                direct = w.get(3).contains("SAVE4");
                regenerate = w.get(3).contains("REGEN5");
                landing =
                    w.get(3).contains("RELIEF2")
                        && w.fields().size() > 6
                        && w.get(5).equals(Packs.PROFILE.fingerprint());
                sizes = landing ? w.get(6) : "";
                send("JOURNEY", "info", "sync");
                status = w.get(4);
              }
              case "GENERATION",
                  "REGENERATE",
                  "SURVEYS",
                  "CHART",
                  "STARTER",
                  "RELIEF_BEGIN",
                  "RELIEF_PART",
                  "RELIEF_END" -> {}
              case "JOURNEY" -> {
                if (w.fields().size() == 10) {
                  validateRow(w.get(0));
                  Integer.parseInt(w.get(1));
                  Integer.parseInt(w.get(2));
                  Charts.row(w.get(9));
                  trip = w.fields();
                } else trip = List.of();
              }
              case "INVALIDATE" -> {
                Charts.clear();
              }
              case "ISLAND_SIZES" -> {
                if (landing
                    && w.get(0).length() <= 32
                    && Arrays.stream(w.get(0).split(",", -1))
                        .allMatch(n -> Spec.SIZES.contains(Integer.parseInt(n)))) sizes = w.get(0);
              }
              case "ELIGIBILITY" -> status = w.get(0);
              case "CATALOG_PAGE", "MAP_METADATA" -> {
                w.fields().forEach(Link::validateRow);
                rows = w.fields();
              }
              case "ISLAND_DETAILS", "PASSPORT_METADATA" -> {
                validateRow(w.get(0));
                if (!w.get(1).isEmpty()) {
                  Spec s = Spec.read(w.get(1));
                  Library.worker.execute(
                      () -> {
                        try {
                          Passport.remember(s, Survey.pixels(w.get(2), false));
                        } catch (Exception e) {
                          Library.error(e);
                        }
                      });
                }
                details = w.fields();
              }
              case "CLAIM_PREPARE" -> {
                token = w.get(0);
                hash = w.get(1);
                status = w.get(2);
              }
              case "CLAIM_CONFIRM" -> {
                job = w.get(1);
                notice = w.get(0) + " " + job;
              }
              case "JOB_STATUS" -> {
                notice = String.join(" ", w.fields());
                if (w.fields().contains("PUBLISHED")) {
                  job = "";
                  notice = Panel.tr("PUBLISHED");
                }
              }
              case "EDITIONS" -> {
                for (var row : w.fields()) UUID.fromString(row.substring(0, 36));
                editions = w.fields().stream().filter(v -> v.length() > 37).toList();
              }
              case "THUMB" -> {
                if (Minecraft.getInstance().gui.screen() instanceof Studio studio)
                  studio.thumb(w.get(0));
              }
              case "REQUEST_STATUS", "ADMIN" -> notes = w.fields();
              case "PASSPORT_ASSET" -> {
                return;
              }
              case "ERROR" -> {
                if (Minecraft.getInstance().gui.screen() instanceof DockScreen d
                    && w.id().equals(d.pending)) {
                  d.failed = true;
                  d.rebuild();
                  return;
                }
                notice = w.get(0);
                token = "";
                out.clear();
              }
              default -> notice = String.join(" ", w.fields());
            }
            if (Minecraft.getInstance().gui.screen() instanceof Workshop page) page.receive(w);
            if (Minecraft.getInstance().gui.screen() instanceof Charts chart) chart.receive(w);
            if (Minecraft.getInstance().gui.screen() instanceof Panel page) page.refresh(w);
          } catch (RuntimeException e) {
            notice = "INCOMPATIBLE";
          }
        });
  }
}
