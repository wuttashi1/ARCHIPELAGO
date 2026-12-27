package arch.client;

import static arch.client.Library.*;
import static arch.client.Panel.tr;

import arch.*;
import arch.Passport.*;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.datatransfer.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class Studio extends Screen {
  final Panel parent;
  final Data data;
  final Path album;
  final Identifier texture = Identifier.parse("archipelago:passport");
  int style, format, edition = 4, zoom, align = 1, accent, x, y, page, version, photoIndex, asset;
  boolean compare, serif, hide, frame = true, jpg, ready, working;
  String note = "";
  BufferedImage photo, early, head;
  Path source;
  final Deque<String> undo = new ArrayDeque<>();

  Studio(Panel parent, Data data) {
    super(Component.literal(tr("passport")));
    this.parent = parent;
    this.data = data;
    if (mc.getConnection() != null) {
      var player = mc.getConnection().getPlayerInfo(data.owner());
      if (player != null) {
        var path = player.getSkin().body().texturePath();
        var texture = mc.getTextureManager().getTexture(path);
        if (texture instanceof DynamicTexture dyn && dyn.getPixels() != null) {
          var n = dyn.getPixels();
          var skin = new BufferedImage(n.getWidth(), n.getHeight(), BufferedImage.TYPE_INT_ARGB);
          skin.setRGB(0, 0, n.getWidth(), n.getHeight(), n.getPixels(), 0, n.getWidth());
          head = portrait(skin);
        } else
          mc.getResourceManager()
              .getResource(path)
              .ifPresent(
                  resource ->
                      worker.execute(
                          () -> {
                            try (var input = resource.open()) {
                              var skin = Pictures.decode(input.readNBytes(1024 * 1024));
                              mc.execute(
                                  () -> {
                                    head = portrait(skin);
                                    render();
                                  });
                            } catch (Exception ignored) {
                            }
                          }));
      }
    }
    album = photos.resolve(UUID.fromString(data.id()).toString());
    load(false, 0);
    Link.editions = List.of();
    if (!data.draft()) Link.send("PASSPORT_ASSET", "list", data.id());
  }

  BufferedImage portrait(BufferedImage skin) {
    if (skin.getWidth() < 48 || skin.getHeight() < 16) return null;
    var face = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
    var g = face.createGraphics();
    g.drawImage(skin, 0, 0, 8, 8, 8, 8, 16, 16, null);
    g.drawImage(skin, 0, 0, 8, 8, 40, 8, 48, 16, null);
    g.dispose();
    return face;
  }

  void load(boolean imported, int step) {
    worker.execute(
        () -> {
          try {
            Files.createDirectories(album);
            if (!album.toRealPath().getParent().equals(photos.toRealPath()))
              throw new IOException();
            Path path = imported ? mc.gameDirectory.toPath().resolve("screenshots") : album;
            if (!Files.isDirectory(path)) return;
            try (var paths = Files.list(path)) {
              var list =
                  paths
                      .filter(
                          v ->
                              !Files.isSymbolicLink(v)
                                  && Files.isRegularFile(v)
                                  && v.getFileName().toString().matches("(?i).+\\.(png|jpe?g)"))
                      .sorted(
                          Comparator.comparingLong((Path v) -> v.toFile().lastModified())
                              .reversed())
                      .toList();
              if (list.isEmpty()) {
                mc.execute(
                    () -> {
                      if (!imported) {
                        photo = early = null;
                        source = null;
                        render();
                      }
                      note = !imported && displayImage() != null ? tr("map") : tr("missing");
                    });
                return;
              }
              photoIndex = Math.floorMod(photoIndex + step, list.size());
              var p = list.get(photoIndex);
              BufferedImage pic = read(p),
                  old = !imported && list.size() > 1 ? read(list.getLast()) : null;
              if (imported) {
                p = album.resolve("import-" + System.currentTimeMillis() + ".png");
                Files.write(p, Pictures.encode(pic, false, 1));
              }
              Path chosen = p;
              mc.execute(
                  () -> {
                    source = chosen;
                    photo = pic;
                    early = old;
                    note = chosen.getFileName().toString();
                    render();
                  });
            }
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  BufferedImage read(Path p) throws IOException {
    if (Files.size(p) > 16 * 1024 * 1024) throw new IOException();
    return Pictures.decode(Files.readAllBytes(p));
  }

  void failure(Exception e) {
    mc.execute(
        () -> {
          working = false;
          note = "! " + e.getClass().getSimpleName();
        });
  }

  Layout layout() {
    return new Layout(
        Style.values()[style],
        Edition.values()[edition],
        format,
        1 + .25 * zoom,
        .5 * align,
        new int[] {0x33b8ae, 0xe68852, 0xa681ce}[accent],
        !hide,
        serif,
        frame,
        compare);
  }

  String preset() {
    return style + "," + format + "," + edition + "," + zoom + "," + align + "," + accent + ","
        + compare + "," + serif + "," + hide + "," + frame;
  }

  void restore(String s) {
    String[] v = s.strip().split(",");
    if (!s.strip().matches("[0-6],[0-4],[0-4],[0-4],[0-2],[0-2](,(true|false)){4}")) return;
    style = Integer.parseInt(v[0]);
    format = Integer.parseInt(v[1]);
    edition = Integer.parseInt(v[2]);
    zoom = Integer.parseInt(v[3]);
    align = Integer.parseInt(v[4]);
    accent = Integer.parseInt(v[5]);
    compare = Boolean.parseBoolean(v[6]);
    serif = Boolean.parseBoolean(v[7]);
    hide = Boolean.parseBoolean(v[8]);
    frame = Boolean.parseBoolean(v[9]);
    rebuildWidgets();
  }

  void button(int row, int col, String label, Runnable task) {
    addRenderableWidget(
        new HarbourUI(
            x + col * cell,
            y + row * pitch,
            cell - 3,
            pitch - 3,
            label,
            "",
            label.equals(tr("save")) || label.equals(tr("publish")),
            () -> {
              try {
                String before = preset();
                task.run();
                if (!before.equals(preset()) && !label.equals("↶")) {
                  if (undo.size() > 30) undo.removeLast();
                  undo.addFirst(before);
                  rebuildWidgets();
                }
              } catch (Exception ex) {
                failure(ex);
              }
            }));
  }

  void confirm(String msg, Runnable task) {
    mc.gui.setScreen(
        new HarbourConfirm(
            ok -> {
              mc.gui.setScreen(this);
              if (ok) task.run();
            },
            title,
            Component.literal(msg)));
  }

  int cell, pitch;

  protected void init() {
    cell = Math.clamp(width / 5, 74, 108);
    pitch = Math.clamp((height - 51) / 9, 20, 28);
    x = width - cell * 2 - 9;
    y = (height - 9 * pitch) / 2 + 7;
    button(0, 0, "‹ " + tr("back"), this::onClose);
    button(
        0,
        1,
        (page + 1) + " / 3  ›",
        () -> {
          page = (page + 1) % 3;
          rebuildWidgets();
        });
    if (page == 0) {
      button(1, 0, tr(Style.values()[style].name()), () -> style = (style + 1) % 7);
      button(1, 1, tr(Edition.values()[edition].name()), () -> edition = (edition + 1) % 5);
      button(
          2,
          0,
          Passport.SIZES[format][0] + "×" + Passport.SIZES[format][1],
          () -> format = (format + 1) % 5);
      button(
          2,
          1,
          jpg ? "JPEG" : "PNG",
          () -> {
            jpg = !jpg;
            rebuildWidgets();
          });
      button(3, 0, tr("photo"), this::capture);
      button(3, 1, tr("import"), () -> load(true, 0));
      button(4, 0, "←", () -> load(false, -1));
      button(4, 1, "→", () -> load(false, 1));
      button(5, 0, tr("beforeAfter"), () -> compare = !compare);
      button(
          5,
          1,
          "↶",
          () -> {
            if (!undo.isEmpty()) restore(undo.removeFirst());
          });
      button(6, 0, tr("save"), () -> export(false));
      button(6, 1, tr("copy"), () -> export(true));
      button(
          7,
          0,
          tr("folder"),
          () -> net.minecraft.util.Util.getPlatform().openFile(exports.toFile()));
      button(
          7,
          1,
          tr("delete"),
          () -> {
            Path p = source;
            if (p != null)
              confirm(
                  tr("delete") + " " + p.getFileName(),
                  () ->
                      worker.execute(
                          () -> {
                            try {
                              Files.delete(p);
                              load(false, 0);
                            } catch (Exception e) {
                              failure(e);
                            }
                          }));
          });
      if (!data.draft()) button(8, 0, tr("publish"), () -> confirm(tr("upload"), this::upload));
    } else if (page == 1) {
      button(1, 0, "× " + (1 + .25 * zoom), () -> zoom = (zoom + 1) % 5);
      button(1, 1, "↔ " + align, () -> align = (align + 1) % 3);
      button(2, 0, tr("color"), () -> accent = (accent + 1) % 3);
      button(2, 1, "Aa", () -> serif = !serif);
      button(3, 0, "▣", () -> frame = !frame);
      button(3, 1, "≡", () -> hide = !hide);
      button(4, 0, "FOV −", () -> fov(-5));
      button(4, 1, "FOV +", () -> fov(5));
      button(
          5,
          0,
          tr("save"),
          () -> {
            var v = preset();
            worker.execute(
                () -> {
                  try {
                    Files.writeString(dir.resolve("preset"), v);
                  } catch (Exception e) {
                    failure(e);
                  }
                });
          });
      button(
          5,
          1,
          tr("load"),
          () ->
              worker.execute(
                  () -> {
                    try {
                      var s = Files.readString(dir.resolve("preset"));
                      mc.execute(() -> restore(s));
                    } catch (Exception e) {
                      failure(e);
                    }
                  }));
    } else if (!data.draft()) {
      button(1, 0, "←", () -> asset = Math.max(0, asset - 1));
      button(1, 1, "→", () -> asset = Math.min(Link.editions.size() - 1, asset + 1));
      button(2, 0, tr("hide"), () -> manage("hide"));
      button(2, 1, tr("delete"), () -> manage("delete"));
      button(3, 0, tr("load"), () -> Link.send("PASSPORT_ASSET", "list", data.id()));
      button(
          3,
          1,
          tr("photo"),
          () ->
              Link.send(
                  "PASSPORT_ASSET", "thumb", data.id(), Link.editions.get(asset).split(" ")[0]));
    }
    render();
  }

  void manage(String op) {
    String id = Link.editions.get(asset).split(" ")[0];
    confirm(op + " " + id, () -> Link.send("PASSPORT_ASSET", op, data.id(), id));
  }

  void fov(int delta) {
    var f = mc.options.fov();
    f.set(Math.clamp(f.get() + delta, 30, 110));
  }

  void capture() {
    if (mc.level == null) {
      note = tr("missing");
      return;
    }
    boolean shown = !mc.gui.hud.isHidden();
    if (shown) mc.gui.hud.toggle();
    mc.gui.setScreen(null);
    java.util.concurrent.CompletableFuture.delayedExecutor(
            450, java.util.concurrent.TimeUnit.MILLISECONDS)
        .execute(
            () ->
                mc.execute(
                    () -> {
                      if (mc.level == null) {
                        if (shown) mc.gui.hud.toggle();
                        return;
                      }
                      Screenshot.takeScreenshot(
                          mc.gameRenderer.mainRenderTarget(),
                          image -> {
                            int w = image.getWidth(), h = image.getHeight();
                            int[] rgb = image.getPixels();
                            image.close();
                            mc.execute(
                                () -> {
                                  if (shown && mc.gui.hud.isHidden()) mc.gui.hud.toggle();
                                  mc.gui.setScreen(this);
                                });
                            worker.execute(
                                () -> {
                                  try {
                                    BufferedImage pic =
                                        new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                                    pic.setRGB(0, 0, w, h, rgb, 0, w);
                                    Files.write(
                                        album.resolve(
                                            Edition.values()[edition]
                                                + "-"
                                                + System.currentTimeMillis()
                                                + ".png"),
                                        Pictures.encode(pic, false, 1));
                                    photoIndex = 0;
                                    load(false, 0);
                                  } catch (Exception e) {
                                    failure(e);
                                  }
                                });
                          });
                    }));
  }

  void thumb(String raw) {
    worker.execute(
        () -> {
          try {
            var image = Pictures.decode(Base64.getDecoder().decode(raw));
            mc.execute(
                () -> {
                  if (mc.gui.screen() == this) {
                    photo = image;
                    source = null;
                    note = "128 px";
                    render();
                  }
                });
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  void upload() {
    if (photo == null || data.draft() || !Link.online()) return;
    String edition = layout().edition().name();
    var src = photo;
    worker.execute(
        () -> {
          try {
            byte[] raw = Pictures.encode(Pictures.fit(src, 1920), true, .85f);
            if (raw.length > Pictures.CAP) throw new IOException();
            var hash = Spec.hash(raw);
            mc.execute(
                () -> {
                  Link.send("PASSPORT_ASSET", "begin", data.id(), edition, "" + raw.length, hash);
                  for (int i = 0; i < raw.length; i += 12288)
                    Link.send(
                        "PASSPORT_ASSET",
                        "data",
                        data.id(),
                        "" + (i / 12288),
                        Base64.getEncoder()
                            .encodeToString(
                                Arrays.copyOfRange(raw, i, Math.min(i + 12288, raw.length))));
                });
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  void export(boolean copy) {
    if (working) return;
    var l = layout();
    boolean jpeg = jpg;
    var src = displayImage();
    var old = early;
    working = true;
    worker.execute(
        () -> {
          try {
            var result = Passport.render(data, l, src, old, head);
            Path p =
                exports.resolve(
                    data.id()
                        + "-"
                        + l.edition()
                        + "-"
                        + System.currentTimeMillis()
                        + (jpeg ? ".jpg" : ".png"));
            if (copy) {
              java.awt.Toolkit.getDefaultToolkit()
                  .getSystemClipboard()
                  .setContents(
                      new Transferable() {
                        public DataFlavor[] getTransferDataFlavors() {
                          return new DataFlavor[] {DataFlavor.imageFlavor};
                        }

                        public boolean isDataFlavorSupported(DataFlavor f) {
                          return DataFlavor.imageFlavor.equals(f);
                        }

                        public Object getTransferData(DataFlavor f)
                            throws UnsupportedFlavorException {
                          if (!isDataFlavorSupported(f)) throw new UnsupportedFlavorException(f);
                          return result;
                        }
                      },
                      null);
            } else
              Files.write(p, Pictures.encode(result, jpeg, .94f), StandardOpenOption.CREATE_NEW);
            mc.execute(
                () -> {
                  working = false;
                  note = copy ? "OK" : p.toAbsolutePath().toString();
                });
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  BufferedImage displayImage() {
    if (photo != null || data.spec() == null) return photo;
    var chart = Passport.map(data.spec(), ChartArt.SIZE);
    if (chart == null || chart.getWidth() != ChartArt.SIZE) return null;
    // Keep an empty album empty. The relief is a visual fallback for the passport only.
    int n = chart.getWidth();
    var banner = new BufferedImage(n * 3, n, BufferedImage.TYPE_INT_RGB);
    var graphics = banner.createGraphics();
    graphics.setColor(new java.awt.Color(chart.getRGB(0, 0)));
    graphics.fillRect(0, 0, n * 3, n);
    graphics.drawImage(chart, n, 0, null);
    graphics.dispose();
    return banner;
  }

  void render() {
    var l = layout();
    var src = displayImage();
    var old = early;
    int n = ++version;
    worker.execute(
        () -> {
          try {
            if (n != version) return;
            var small = Pictures.fit(Passport.render(data, l, src, old, head), 720);
            mc.execute(
                () -> {
                  if (mc.gui.screen() != this || version != n) return;
                  var image = new NativeImage(small.getWidth(), small.getHeight(), false);
                  for (int u = 0; u < small.getWidth(); u++)
                    for (int v = 0; v < small.getHeight(); v++)
                      image.setPixel(u, v, small.getRGB(u, v));
                  mc.getTextureManager()
                      .register(texture, new DynamicTexture(() -> "ARCH / Passport", image));
                  ready = true;
                });
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  public void removed() {
    version++;
    if (ready) mc.getTextureManager().release(texture);
    ready = false;
  }

  public void onClose() {
    mc.gui.setScreen(parent);
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    HarbourUI.backdrop(g, width, height);
    HarbourUI.panel(g, x - 6, y - 25, cell * 2 + 9, 9 * pitch + 31, 0xff376171, 0xff071b2b);
    HarbourUI.mast(g, x - 4, y - 23, cell * 2 + 5, 20, tr("passport"));
    super.extractRenderState(g, mx, my, delta);
    int[] sz = Passport.SIZES[format];
    double k = Math.min((x - 16.) / sz[0], (height - 40.) / sz[1]);
    int w = (int) (sz[0] * k), h = (int) (sz[1] * k);
    if (ready)
      g.blit(texture, (x - w) / 2, (height - h) / 2, (x + w) / 2, (height + h) / 2, 0f, 1f, 0f, 1f);
    g.text(
        font,
        font.plainSubstrByWidth(working ? "…" : note, width - 12),
        6,
        height - 13,
        0xff85eadb);
    if (page == 2 && asset >= 0 && asset < Link.editions.size())
      g.text(
          font,
          font.plainSubstrByWidth(Link.editions.get(asset).substring(37), 140),
          x,
          y + 4 * pitch + 3,
          0xffffffff);
    if (!data.draft())
      g.text(font, font.plainSubstrByWidth(Link.notice, 140), x, y + 9 * pitch + 7, 0xffb5caff);
  }
}
