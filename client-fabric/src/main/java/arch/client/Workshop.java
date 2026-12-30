package arch.client;

import static arch.client.Library.mc;
import static arch.client.Panel.tr;

import arch.*;
import com.mojang.blaze3d.platform.NativeImage;
import java.util.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Pick a field, enter the integrated world, then publish the saved full-resolution project. */
final class Workshop extends Screen {
  final Screen back;
  final Identifier picture = Identifier.parse("archipelago:draft");
  int size, side, x, y, col, step;
  boolean waiting, uploaded, reading, preparing, finalizing;
  int acknowledged;
  EditBox name;
  Spec spec;
  Relief relief;
  Relief.Origin origin;
  byte[] data;
  int surfaceLength, buildingCount, omitted;
  int queue, generated;
  String pace = "ACTIVE";
  boolean generating;
  String digest, profile;

  static String profile() {
    var loader = net.fabricmc.loader.api.FabricLoader.getInstance();
    var dnt = loader.getModContainer("mr_dungeons_andtaverns");
    var city = loader.getModContainer("mr_dungeons_andtavernsancientcityoverhaul");
    if (dnt.isEmpty() && city.isEmpty()) return "base";
    if (dnt.isPresent()
        && city.isPresent()
        && dnt.get().getMetadata().getVersion().getFriendlyString().equals("5.3.2")
        && city.get().getMetadata().getVersion().getFriendlyString().equals("3.4")) return "dnt";
    return "unknown";
  }

  Spec identity;
  boolean extracting;
  String message = "";
  UUID request;
  String token;
  int sent;
  long responseDeadline;

  public void tick() {
    if (waiting && System.nanoTime() > responseDeadline) {
      if (token != null && sent < data.length) Link.send("RELIEF_ABORT", token);
      error(tr("TRANSFER_FAILED"));
    }
  }

  Workshop(Screen back) {
    this(back, null);
  }

  Workshop(Screen back, Spec project) {
    super(Component.literal(tr("workshop")));
    this.back = back;
    spec = project;
    if (spec != null) size = Spec.SIZES.indexOf(spec.size());
  }

  public boolean isPauseScreen() {
    return false;
  }

  public void onClose() {
    if (preparing && Preview.opening) return;
    Expedition.cancel();
    if (Harvest.active != null) Harvest.active = null;
    if (waiting && token != null && !finalizing) Link.send("RELIEF_ABORT", token);
    mc.gui.setScreen(back);
  }

  public void removed() {
    if (uploaded) mc.getTextureManager().release(picture);
    uploaded = false;
  }

  static void openProject(Screen back, Spec p) {
    var w = new Workshop(back, p);
    if (!java.nio.file.Files.isRegularFile(Harvest.file(p))) {
      w.message = tr("needSurvey");
      mc.gui.setScreen(w);
      return;
    }
    w.reading = true;
    w.generating = Link.online() && Link.regenerate;
    w.profile = profile();
    boolean direct = Link.online() && Link.direct;
    w.extracting = direct;
    var world = mc.getLevelSource().getBaseDir().resolve(Preview.folder(p));
    mc.gui.setScreen(w);
    Library.worker.execute(
        () -> {
          try {
            var saved = Harvest.saved(p);
            byte[] data = saved.data();
            byte[] raw = Relief.unpack(p.size(), data);
            Relief r = new Relief(p, raw);
            if (w.generating) {
              w.digest = Spec.hash(raw);
              if (!w.profile.equals("unknown"))
                w.identity = saved.origin().generation(p, w.profile, w.digest);
            }
            byte[] payload = data;
            if (direct) {
              var archive = new SaveReader(r, saved.origin()).read(world);
              byte[] extra = archive.encode(p.size());
              Cargo.decode(extra, p.size());
              w.surfaceLength = data.length;
              w.buildingCount = archive.buildings.size();
              w.omitted = archive.omitted;
              payload = Arrays.copyOf(data, data.length + extra.length);
              System.arraycopy(extra, 0, payload, data.length, extra.length);
              w.identity = saved.origin().identity(p, payload);
              System.out.println(
                  "ARCH SAVE4 structures="
                      + w.buildingCount
                      + " omitted="
                      + w.omitted
                      + " bytes="
                      + extra.length);
            }
            byte[] ready = payload;
            mc.execute(
                () -> {
                  if (mc.gui.screen() == w) w.ready(r, ready, saved.origin());
                });
          } catch (Exception e) {
            e.printStackTrace();
            mc.execute(
                () -> {
                  if (mc.gui.screen() == w) w.error(tr(direct ? "saveFailure" : "invalid"));
                });
          }
        });
  }

  void error(String text) {
    message = text;
    preparing = waiting = reading = finalizing = false;
    rebuildWidgets();
  }

  void ready(Relief result, byte[] encoded, Relief.Origin origin) {
    this.origin = origin;
    reading = false;
    data = encoded;
    relief = result;
    message = "";
    rebuildWidgets();
  }

  boolean allowed() {
    return !Link.online()
        || Arrays.asList(Link.sizes.split(",")).contains("" + Spec.SIZES.get(size));
  }

  void action(int n, String label, String icon, boolean primary, Runnable task) {
    var b =
        addRenderableWidget(
            new HarbourUI(x + side + 6, y + n * step, col, step - 3, label, icon, primary, task));
    b.active = !waiting || n == 6;
  }

  protected void init() {
    int widthBudget = Math.min(515, width - 16);
    col = Math.min(175, widthBudget / 2 - 3);
    side = Math.min(height - 54, widthBudget - col - 6);
    step = Math.clamp(side / 7, 20, 29);
    x = (width - side - col - 6) / 2;
    y = (height - side) / 2;
    int n = Spec.SIZES.get(size);
    var h = Harvest.active;
    if (h != null || waiting || reading || preparing) {
      if (!preparing)
        addRenderableWidget(
            new HarbourUI(
                width / 2 - 70,
                height / 2 + 57,
                140,
                21,
                finalizing ? tr("hideWait") : tr("cancel"),
                "",
                false,
                this::onClose));
      return;
    }
    if (spec == null) {
      String label = name == null ? tr("isleName") : name.getValue();
      name = addRenderableWidget(HarbourUI.input(x + side + 6, y, col, step - 3, tr("rename")));
      name.setMaxLength(32);
      name.setValue(label);
      for (int j = 0; j < 6; j++) {
        int k = j, v = Spec.SIZES.get(j);
        var b =
            addRenderableWidget(
                new HarbourUI(
                    x + side + 6 + (j % 2) * (col / 2),
                    y + (1 + j / 2) * step,
                    col / 2 - 1,
                    step - 3,
                    "" + v,
                    "map",
                    size == k,
                    () -> {
                      size = k;
                      rebuildWidgets();
                    }));
      }
      action(4, tr("generate"), "wheat", true, this::generate);
      action(
          5,
          tr("projects"),
          "book",
          false,
          () -> {
            var p = new Panel(back);
            mc.gui.setScreen(p);
            p.deck();
          });
    } else if (h == null && !reading) {
      if (relief != null) {
        try {
          Survey map = relief.map(new UUID(0, 0), 0, "", 0, 0, 63);
          int[] pixels = ChartArt.render(map.chart());
          int d = ChartArt.SIZE;
          var img = new NativeImage(d, d, false);
          for (int k = 0; k < pixels.length; k++) img.setPixel(k % d, k / d, pixels[k]);
          if (uploaded) mc.getTextureManager().release(picture);
          mc.getTextureManager().register(picture, new DynamicTexture(() -> "Island survey", img));
          uploaded = true;
        } catch (Exception e) {
          message = tr("invalid");
        }
        if (Link.online()) {
          action(3, tr("landHere"), "oak_boat", allowed(), this::confirm);
          if (!allowed())
            action(
                4,
                tr("request"),
                "feather",
                false,
                () -> {
                  Link.send("REQUEST_SUBMIT", project().encode(), "Tectonic " + n + " x " + n);
                  message = tr("PENDING");
                });
        } else if (Library.back != null)
          action(3, tr("goServer"), "ender_pearl", true, this::returnToServer);
      }
      if (Library.preview() && spec.equals(Library.current)) {
        action(
            4,
            tr("lookAround"),
            "spyglass",
            relief == null || Library.back == null,
            () -> mc.gui.setScreen(null));
        action(5, tr("surveyHere"), "map", false, () -> Harvest.begin(spec));
      } else if (relief != null)
        action(
            5,
            tr("explore"),
            "spyglass",
            false,
            () -> {
              mc.gui.setScreen(
                  new HarbourConfirm(
                      ok -> {
                        mc.gui.setScreen(this);
                        if (ok) Library.open(spec);
                      },
                      Component.literal(spec.name()),
                      Component.literal(
                          (mc.getCurrentServer() == null ? "" : tr("disconnect") + " ")
                              + tr("openPreview"))));
            });
      else action(5, tr("generateOne"), "spyglass", true, () -> openWorld(spec));
    }
    action(6, h == null ? tr("back") : tr("cancel"), "oak_door", false, this::onClose);
  }

  void generate() {
    try {
      Spec s = Spec.basic(new Random().nextLong(), Spec.SIZES.get(size), name.getValue().strip());
      openWorld(s);
    } catch (Exception e) {
      message = tr("invalid");
    }
  }

  void openWorld(Spec s) {
    String hint =
        (mc.getCurrentServer() != null ? tr("disconnect") + " " : "")
            + tr("packOpen")
            + (s.size() >= 1000 ? " " + tr("largeHint") : "");
    mc.gui.setScreen(
        new HarbourConfirm(
            ok -> {
              if (!ok) {
                mc.gui.setScreen(spec == null ? this : back);
                return;
              }
              spec = s;
              preparing = true;
              message = "";
              mc.gui.setScreen(this);
              Library.worker.execute(
                  () -> {
                    try {
                      var file = Library.dir.resolve(s.id() + ".spec");
                      java.nio.file.Files.createDirectories(Library.dir);
                      if (!java.nio.file.Files.exists(file))
                        java.nio.file.Files.writeString(
                            file, s.encode(), java.nio.file.StandardOpenOption.CREATE_NEW);
                      mc.execute(
                          () -> {
                            if (mc.gui.screen() != this) return;
                            if (Library.cards.stream().noneMatch(c -> c.s().equals(s)))
                              Library.cards.addFirst(new Library.Card(s, null, "26.2 · Tectonic"));
                            Harvest.launch(s);
                          });
                    } catch (Exception e) {
                      mc.execute(() -> error(tr("invalid")));
                    }
                  });
            },
            Component.literal(s.name() + " · " + s.size() + " × " + s.size()),
            Component.literal(hint),
            tr("begin")));
  }

  void returnToServer() {
    if (Library.back == null) return;
    Harvest.returning = spec;
    mc.disconnectWithSavingScreen();
    Library.reconnect();
  }

  Spec project() {
    if (identity != null) return identity;
    return Link.structures && origin != null
        ? origin.identity(spec, data)
        : Relief.identity(spec, data);
  }

  void confirm() {
    if (waiting || relief == null) return;
    if (generating && profile.equals("unknown")) {
      error(tr("GENERATOR_PROFILE"));
      return;
    }
    mc.gui.setScreen(
        new HarbourConfirm(
            ok -> {
              mc.gui.setScreen(this);
              if (!ok) return;
              waiting = true;
              responseDeadline = System.nanoTime() + 35000000000L;
              sent = acknowledged = 0;
              finalizing = false;
              token = null;
              if (generating) {
                if (!Link.regenerate || origin == null || identity == null) {
                  error(tr("INCOMPATIBLE"));
                  return;
                }
                finalizing = true;
                queue = generated = 0;
                message = tr("regenWait");
                request =
                    Link.query(
                        "REGENERATE",
                        identity.encode(),
                        "" + origin.x(),
                        "" + origin.z(),
                        Packs.PROFILE.fingerprint(),
                        profile,
                        digest);
                rebuildWidgets();
                return;
              }
              message = tr("loading");
              var args =
                  new ArrayList<>(
                      java.util.List.of(
                          project().encode(), "" + data.length, Packs.PROFILE.fingerprint()));
              if (Link.structures && origin != null) {
                if (surfaceLength != 0 && !Link.direct) {
                  error(tr("INCOMPATIBLE"));
                  return;
                }
                args.add("" + origin.x());
                args.add("" + origin.z());
                if (surfaceLength != 0) {
                  args.add("SAVE4");
                  args.add("" + surfaceLength);
                }
              }
              request = Link.query("RELIEF_BEGIN", args.toArray(String[]::new));
              rebuildWidgets();
            },
            Component.literal(spec.name() + " · " + spec.size() + " × " + spec.size()),
            Component.literal(
                generating
                    ? tr("regenHint")
                    : surfaceLength == 0
                        ? tr("transferHint")
                        : tr("directHint")
                            + " "
                            + buildingCount
                            + ". "
                            + tr("outsideHint")
                            + " "
                            + omitted
                            + "."),
            tr("landHere")));
  }

  void receive(Wire w) {
    if (!waiting && w.op().equals("ISLAND_SIZES")) rebuildWidgets();
    if (!waiting) return;
    if (generating && w.op().equals("GENERATION") && w.get(0).equals(identity.id().toString())) {
      queue = Integer.parseInt(w.get(1));
      generated = Integer.parseInt(w.get(2));
      pace = w.fields().size() > 3 ? w.get(3) : "ACTIVE";
      if (pace.equals("DIFFERENT") && mc.player != null)
        mc.player.sendSystemMessage(Component.literal(tr("regenDiff")));
      responseDeadline = System.nanoTime() + 120000000000L;
      return;
    }
    if (generating && w.op().equals("REGENERATE") && w.id().equals(request)) {
      queue = Integer.parseInt(w.get(0));
      responseDeadline = System.nanoTime() + 120000000000L;
      return;
    }
    if (w.op().equals("ERROR")) {
      String reason = tr(w.get(0));
      error(reason.startsWith("arch.") ? tr("TRANSFER_FAILED") : reason);
      return;
    }
    if (w.id().equals(request)) {
      responseDeadline = System.nanoTime() + (w.op().equals("RELIEF_END") ? 960 : 35) * 1000000000L;
      if (w.op().equals("RELIEF_BEGIN")) token = w.get(0);
      if (w.op().equals("RELIEF_PART")) acknowledged = sent;
      if (w.op().equals("RELIEF_BEGIN") || w.op().equals("RELIEF_PART")) {
        if (sent < data.length) {
          int to = Math.min(data.length, sent + Relief.PART);
          request =
              Link.query(
                  "RELIEF_PART",
                  token,
                  "" + sent,
                  Base64.getEncoder().encodeToString(Arrays.copyOfRange(data, sent, to)));
          sent = to;
          message = tr("publish") + " · " + sent * 100L / data.length + " %";
        } else {
          finalizing = true;
          rebuildWidgets();
          request = Link.query("RELIEF_END", token);
          message = tr("landingWait");
        }
      }
    }
    if (w.op().equals("JOURNEY")
        && Link.trip.size() == 10
        && Link.trip.getFirst().contains("|" + spec.name() + "|")) {
      waiting = false;
      mc.gui.setScreen(new Charts(back, 1));
    }
  }

  void progress(GuiGraphicsExtractor g) {
    var job = Harvest.active;
    int w = Math.min(width - 24, 364), l = (width - w) / 2, t = height / 2 - 84;
    String title = tr(waiting ? "sending" : reading ? "reading" : "building");
    String status =
        tr(
            preparing
                ? "packsWait"
                : reading
                    ? "loading"
                    : job != null
                        ? (job.saving ? "saveMap" : "drawMap")
                        : finalizing ? "landingWait" : token == null ? "contact" : "sendMap");
    String tip =
        tr(
            preparing
                ? "downloadTip"
                : reading
                    ? (extracting ? "archiveTip" : "readingTip")
                    : job != null ? "worldTip" : finalizing ? "serverTip" : "uploadTip");
    int done = job != null ? job.done : acknowledged,
        total = job != null ? job.total : waiting && token != null && !finalizing ? data.length : 0;
    if (generating && waiting) {
      title = tr("regenTitle");
      status =
          pace.equals("PAUSED")
              ? tr("regenPaused")
              : queue > 0
                  ? tr("regenQueue") + " " + queue
                  : tr(pace.equals("SLOW") ? "regenSlow" : "regenWait");
      tip = tr("regenTip");
      done = generated;
      total = queue > 0 && !pace.equals("PAUSED") ? 0 : 100;
    }
    int pct = total == 0 ? 0 : (int) (100L * done / total);
    HarbourUI.panel(g, l - 2, t - 2, w + 4, 139, 0xff427881, 0xff081d2c);
    HarbourUI.mast(g, l, t, w, 42, title);
    g.text(font, status, l + 13, t + 54, 0xffb8fff0, false);
    if (total > 0) {
      String stat = pct + " %";
      g.text(font, stat, l + w - 13 - font.width(stat), t + 54, Charts.GOLD, false);
    }
    int length = w - 26, y = t + 72;
    g.fill(l + 13, y, l + 13 + length, y + 5, 0xff193b4a);
    if (total > 0)
      g.fill(l + 13, y, l + 13 + (int) ((long) length * done / total), y + 5, Charts.TEAL);
    else {
      int pos = (int) ((length - 42) * (.5 + .5 * Math.sin(System.nanoTime() / 450000000.)));
      g.fill(l + 13 + pos, y, l + 55 + pos, y + 5, Charts.TEAL);
    }
    int line = t + 88;
    for (var r : font.split(Component.literal(tip), w - 26)) {
      g.text(font, r, l + 13, line, 0xffbedbe5, false);
      line += 12;
    }
    if (spec != null)
      g.text(
          font,
          font.plainSubstrByWidth(
              spec.name() + "  ·  " + spec.size() + " × " + spec.size(), w - 26),
          l + 13,
          t + 118,
          0xff86abba,
          false);
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    HarbourUI.backdrop(g, width, height);
    if (Harvest.active != null || waiting || reading || preparing) {
      progress(g);
      super.extractRenderState(g, mx, my, delta);
      return;
    }
    g.centeredText(
        font,
        tr(relief == null ? "workshop" : Link.online() ? "serverStep" : "readyStep"),
        width / 2,
        y - 17,
        Charts.TEAL);
    HarbourUI.panel(g, x, y, side, side, 0xff427881, 0xff0a3349);
    int cx = x + side / 2, cy = y + side / 2, n = Spec.SIZES.get(size), right = x + side + 10;
    if (uploaded && relief != null) {
      g.blit(picture, x + 2, y + 2, x + side - 2, y + side - 2, 0, 1, 0, 1);
      g.text(font, font.plainSubstrByWidth(spec.name(), col - 6), right, y + 3, Charts.GOLD);
      g.text(font, n + " × " + n, right, y + 16, Charts.TEAL);
      g.text(
          font,
          relief.area + " m² · " + (relief.area * 100L / n / n) + "%",
          right,
          y + 29,
          Charts.PAPER);
      g.text(
          font, "Y " + (63 + relief.minY) + " – " + (63 + relief.maxY), right, y + 42, Charts.DIM);

    } else {
      int h = side / 5;
      g.blit(HarbourUI.SCENE, x + 1, y + 1, x + side - 1, y + h, 0, 1, 0, 1);
      g.centeredText(font, n + " × " + n, cx, cy - 24, Charts.GOLD);
      g.centeredText(font, "Tectonic", cx, cy - 6, Charts.PAPER);
      g.centeredText(font, "Geophilic · Structory", cx, cy + 6, Charts.DIM);
    }
    String msg =
        !message.isBlank()
            ? message
            : !allowed()
                ? tr("sizeGate")
                : relief == null
                    ? tr("packHint")
                    : Link.online()
                        ? tr("finalTip")
                        : Library.back != null ? tr("returnTip") : tr("offlineTip");
    g.centeredText(
        font, font.plainSubstrByWidth(msg, width - 10), width / 2, y + side + 7, Charts.TEAL);
    if (spec == null && name != null) HarbourUI.well(g, name, step - 3);
    super.extractRenderState(g, mx, my, delta);
  }
}
