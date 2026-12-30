package arch.client;

import arch.*;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.screens.TitleScreen;

public class GameChecks implements ClientModInitializer {
  static final Spec SPIKE =
      new Spec(
          new UUID(42, 2),
          "Meridian",
          42,
          150,
          Spec.Profile.RANDOM,
          Spec.Region.AUTO,
          50,
          50,
          100,
          50,
          1,
          1,
          45);

  public void onInitializeClient() {

    if (Boolean.getBoolean("arch.studio"))
      ClientTickEvents.END_CLIENT_TICK.register(
          new ClientTickEvents.EndTick() {
            int stage, time;
            final Spec demo =
                new Spec(
                    UUID.randomUUID(),
                    "Лагуна",
                    42,
                    150,
                    Spec.Profile.HILLS,
                    Spec.Region.TROPICS,
                    50,
                    45,
                    95,
                    60,
                    1,
                    1,
                    65);

            void next() {
              System.out.println("ARCH-STUDIO " + (++stage));
              time = 0;
            }

            public void onEndTick(net.minecraft.client.Minecraft mc) {
              if (stage == 2 && time % 100 == 99 && mc.gui.screen() != null) {
                var ui = mc.gui.screen();
                System.out.println(
                    "LOCAL UI "
                        + ui.getClass()
                        + " "
                        + ui.getTitle()
                        + " "
                        + ui.children().stream()
                            .map(
                                ch ->
                                    ch
                                            instanceof
                                            net.minecraft.client.gui.components.AbstractWidget b
                                        ? b.getMessage().getString()
                                        : "")
                            .toList());
                if (ui instanceof net.minecraft.client.gui.screens.ConfirmScreen)
                  for (var ch : ui.children())
                    if (ch instanceof net.minecraft.client.gui.components.Button b
                        && b.active
                        && java.util.List.of(
                                "Да",
                                "Yes",
                                "Продолжить",
                                "Proceed",
                                "Continue",
                                "Создать мир",
                                "Create World",
                                "Всё равно продолжить",
                                "I know what I'm doing!",
                                "Я знаю, что делаю!")
                            .contains(b.getMessage().getString())) {
                      b.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                      break;
                    }
              }
              if (++time
                  > (Boolean.getBoolean("arch.landing")
                          || Integer.getInteger("arch.packtest", 0) > 0
                      ? 5200
                      : 650)) {
                mc.stop();
                return;
              }
              if (stage == 0 && mc.gui.screen() instanceof TitleScreen && time > 65) {
                Library.cards.add(Library.sample(demo));
                Library.cards.add(Library.sample(SPIKE));
                Panel page = new Panel(new TitleScreen());
                mc.gui.setScreen(page);
                page.go(Panel.Tab.GALLERY);
                next();
              } else if (stage == 1 && time > 25) {
                next();
                Library.open(demo);
              } else if (stage == 2 && mc.player != null && mc.gui.screen() == null && time > 90) {
                var server = mc.getSingleplayerServer();
                System.out.println(
                    "ARCH-LOCAL "
                        + server.getPackRepository().getSelectedIds()
                        + " Nether "
                        + server.getLevel(net.minecraft.world.level.Level.NETHER).getMinY());
                next();
              } else if (stage == 3 && time > 135) {
                next();
                Panel page = new Panel(null);
                page.draft(demo);
              } else if (stage == 4 && time > 40 && mc.gui.screen() instanceof Studio editor) {
                next();
                editor.capture();
              } else if (stage == 5
                  && time > 50
                  && mc.gui.screen() instanceof Studio editor
                  && editor.photo != null) {
                next();
                editor.export(false);
                net.minecraft.client.Screenshot.takeScreenshot(
                    mc.gameRenderer.mainRenderTarget(),
                    img -> {
                      try {
                        img.writeToFile(java.nio.file.Path.of("studio.png"));
                      } catch (Exception ex) {
                        ex.printStackTrace();
                      } finally {
                        img.close();
                      }
                    });
              } else if (stage == 6 && time > 50) {
                next();
                mc.disconnectWithSavingScreen();
                mc.stop();
              } else if (stage == 7 && mc.player != null && mc.gui.screen() == null && time > 90) {
                next();
                Library.open(demo);
              } else if (stage == 8 && mc.player != null && mc.gui.screen() == null && time > 90) {
                next();
                mc.disconnectWithSavingScreen();
                mc.stop();
              }
            }
          });
    if (Boolean.getBoolean("arch.nettest"))
      ClientTickEvents.END_CLIENT_TICK.register(
          new ClientTickEvents.EndTick() {
            int time, stage;
            Charts c;
            int tabTicks, titleTicks, galleryTicks;
            Panel home;
            IslandDeck deckTest;

            void step() {
              System.out.println("CHECK " + (++stage));
              time = 0;
            }

            void shot(net.minecraft.client.Minecraft mc, String name) {
              System.out.println(
                  "SHOT "
                      + name
                      + " "
                      + mc.getWindow().getWidth()
                      + "x"
                      + mc.getWindow().getHeight()
                      + " FPS "
                      + mc.getFps()
                      + " heap "
                      + ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
                          >> 20));
              net.minecraft.client.Screenshot.takeScreenshot(
                  mc.gameRenderer.mainRenderTarget(),
                  img -> {
                    try {
                      img.writeToFile(java.nio.file.Path.of(name + ".png"));
                    } catch (Exception e) {
                      e.printStackTrace();
                    } finally {
                      img.close();
                    }
                  });
            }

            public void onEndTick(net.minecraft.client.Minecraft mc) {
              if (++time
                  > (Boolean.getBoolean("arch.landing")
                          || Integer.getInteger("arch.packtest", 0) > 0
                      ? 5200
                      : 650)) {
                System.out.println("TIMEOUT " + stage + " " + Link.notice);
                shot(mc, "timeout");
                mc.stop();
                return;
              }
              if (time < 30) return;
              switch (stage) {
                case 0 -> {
                  if (mc.gui.screen() instanceof TitleScreen) {
                    if (titleTicks == 0) {
                      mc.getWindow().setWindowed(1280, 720);
                      mc.options.guiScale().set(2);
                      mc.resizeGui();
                    }
                    if (titleTicks++ < 60) return;
                    if (Boolean.getBoolean("arch.batchTest")) {
                      home = new Panel(new TitleScreen());
                      mc.gui.setScreen(home);
                      home.go(Panel.Tab.HOME);
                      stage = 73;
                      time = 0;
                      return;
                    }
                    if (Boolean.getBoolean("arch.panels")) {
                      home = new Panel(new TitleScreen());
                      mc.gui.setScreen(home);
                      home.go(Panel.Tab.NEW);
                      stage = 61;
                      time = 0;
                      return;
                    }
                    if (Integer.getInteger("arch.packtest", 0) > 0
                        && !Boolean.getBoolean("arch.landing")) {
                      var local =
                          Spec.basic(42L, Integer.getInteger("arch.packtest"), "Мыс Рассвета");
                      System.out.println("PACKTEST " + local.encode());
                      Library.cards.add(Library.sample(local));

                      try {
                        java.nio.file.Files.writeString(
                            Library.dir.resolve(local.id() + ".spec"), local.encode());
                      } catch (Exception e) {
                        throw new AssertionError(e);
                      }
                      Harvest.launch(local);
                      stage = 30;
                      time = 0;
                      return;
                    }
                    shot(mc, "title");
                    var launch =
                        mc.gui.screen().children().stream()
                            .filter(HarbourUI.class::isInstance)
                            .map(HarbourUI.class::cast)
                            .findFirst()
                            .orElseThrow();
                    launch.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                    stage = 11;
                    time = 0;
                  }
                }
                case 76 -> {
                  if (Link.trip.size() != 10) return;
                  mc.getConnection().sendCommand("island add RingPilot");
                  step();
                }
                case 77 -> {
                  mc.getConnection().sendCommand("island projects");
                  step();
                }
                case 78 -> {
                  if (!(mc.gui.screen() instanceof IslandDeck deck))
                    throw new AssertionError("Atlas bridge");
                  shot(mc, "online-deck");
                  home = new Panel(null);
                  mc.gui.setScreen(home);
                  home.q = "RingPilot";
                  home.catalog(true);
                  step();
                }
                case 79 -> {
                  String owned =
                      Link.rows.stream()
                          .filter(r -> Panel.split(r)[14].equals("OWNER"))
                          .findFirst()
                          .orElseThrow();
                  Link.send("ISLAND_DETAILS", Panel.split(owned)[0]);
                  step();
                }
                case 80 -> {
                  if (home.tab != Panel.Tab.DETAILS
                      || !Link.details.get(3).contains("RingPilot")
                      || !home.uploaded) throw new AssertionError("Missing card");
                  shot(mc, "resident");
                  mc.gui.setScreen(null);
                  mc.getConnection().sendCommand("island menu");
                  step();
                }
                case 81 -> {
                  if (mc.gui.screen() == null) throw new AssertionError("Missing inventory");
                  shot(mc, "new-dock");
                  mc.player.closeContainer();
                  mc.disconnectWithSavingScreen();
                  mc.stop();
                }
                case 73 -> {
                  shot(mc, "welcome");
                  home.go(Panel.Tab.GUIDE);
                  step();
                }
                case 74 -> {
                  shot(mc, "guide");
                  home.go(Panel.Tab.NEW);
                  step();
                }
                case 75 -> {
                  shot(mc, "quick-start");
                  home.seed = "42";
                  home.children().stream()
                      .filter(
                          c ->
                              c instanceof HarbourUI b
                                  && b.getMessage().getString().equals(Panel.tr("makeCards")))
                      .map(c -> (HarbourUI) c)
                      .findFirst()
                      .orElseThrow()
                      .onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                  stage = 82;
                  time = 0;
                }
                case 82 -> {
                  if (!(mc.gui.screen() instanceof IslandDeck deck) || deck.prints.size() != 3)
                    return;
                  if (deck.projects.size() != 3
                      || Harvest.pending != null
                      || mc.getSingleplayerServer() != null) throw new AssertionError();
                  for (var s : deck.projects)
                    if (java.nio.file.Files.exists(
                        mc.getLevelSource().getBaseDir().resolve(Preview.folder(s))))
                      throw new AssertionError();
                  deckTest = deck;
                  shot(mc, "sketches");
                  deck.remove(deck.projects.getFirst());
                  step();
                }
                case 83 -> {
                  shot(mc, "delete-card");
                  var confirm = (HarbourConfirm) mc.gui.screen();
                  ((HarbourUI) confirm.children().getFirst())
                      .onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                  step();
                }
                case 84 -> {
                  if (deckTest.moving) return;
                  if (deckTest.projects.size() != 2 || deckTest.last == null)
                    throw new AssertionError("Delete");
                  deckTest.undo();
                  step();
                }
                case 85 -> {
                  if (deckTest.moving) return;
                  if (deckTest.projects.size() != 3 || deckTest.last != null)
                    throw new AssertionError("Undo");
                  mc.options.guiScale().set(3);
                  mc.resizeGui();
                  home.go(Panel.Tab.GUIDE);
                  mc.gui.setScreen(home);
                  step();
                }
                case 86 -> {
                  shot(mc, "small-guide");
                  mc.options.guiScale().set(2);
                  mc.resizeGui();
                  mc.gui.setScreen(deckTest);
                  step();
                }
                case 87 -> {
                  deckTest.primary.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                  step();
                }
                case 88 -> {
                  shot(mc, "build-one");
                  ((HarbourUI) ((HarbourConfirm) mc.gui.screen()).children().getFirst())
                      .onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                  step();
                }
                case 89 -> {
                  if (Harvest.active != null && galleryTicks++ == 2) shot(mc, "mapping");
                  if (mc.gui.screen() instanceof Workshop w && w.relief != null) step();
                }
                case 91,
                    92,
                    93,
                    94,
                    95,
                    96,
                    101,
                    102,
                    103,
                    104,
                    105,
                    106,
                    107,
                    108,
                    109,
                    110,
                    111,
                    112,
                    113,
                    114,
                    115,
                    116,
                    117,
                    118,
                    119,
                    120,
                    121,
                    122,
                    123,
                    124,
                    125 -> {
                  if (!(mc.gui.screen() instanceof DockScreen d)) return;
                  switch (stage) {
                    case 91 -> {
                      shot(mc, "fabric-dock");
                      d.press(40, "L", "");
                    }
                    case 92 -> d.press(4, "L", "");
                    case 93 -> {
                      if (!d.question) throw new AssertionError();
                      d.press(-1, "TEXT", "Центральный");
                    }
                    case 94 -> {
                      if (d.rows.stream().noneMatch(r -> r.label().contains("Центральный")))
                        throw new AssertionError("Search");
                      d.onClose();
                      mc.getConnection().sendCommand("arch admin menu");
                    }
                    case 95 -> {
                      shot(mc, "fabric-admin");
                      d.press(10, "L", "");
                    }
                    case 96 -> {
                      if (!d.players() || d.row(10) == null) throw new AssertionError("Directory");
                      shot(mc, "fabric-players");
                      d.box.setValue("menupi");
                      d.setFocused(d.box);
                      if (!d.keyPressed(new net.minecraft.client.input.KeyEvent(257, 0, 0)))
                        throw new AssertionError("Enter");
                      stage = 100;
                    }
                    case 101 -> {
                      if (!d.players() || !d.row(10).label().equals("MenuPilot") || d.results != 1)
                        throw new AssertionError("Player search");
                      if (d.row(11).label().startsWith("✓")) d.press(11, "L", "");
                      else {
                        d.press(11, "L", "");
                        stage = 102;
                      }
                    }
                    case 102 -> d.press(11, "L", "");
                    case 103 -> {
                      if (!d.row(11).label().startsWith("✓")) throw new AssertionError("Build");
                      shot(mc, "fabric-search");
                      d.press(10, "L", "");
                    }
                    case 104 -> {
                      shot(mc, "fabric-profile");
                      if (!d.row(12).label().startsWith("✓")) throw new AssertionError("Profile");
                      d.press(14, "L", "");
                    }
                    case 105 -> {
                      shot(mc, "fabric-starter-access");
                      d.press(10, "L", "");
                    }
                    case 106 -> {
                      shot(mc, "fabric-confirm");
                      d.press(21, "L", "");
                    }
                    case 107 -> {
                      if (d.rows.stream().filter(r -> r.label().startsWith("✓")).count() != 6)
                        throw new AssertionError("Full");
                      d.press(13, "L", "");
                    }
                    case 108 -> {
                      if (!d.row(13).label().startsWith("×") || !d.row(12).label().startsWith("✓"))
                        throw new AssertionError("Separate rights");
                      shot(mc, "fabric-custom-access");
                      d.press(13, "L", "");
                    }
                    case 109 -> d.press(10, "L", "");
                    case 110 -> d.press(21, "L", "");
                    case 111 -> {
                      if (d.rows.stream().anyMatch(r -> r.label().startsWith("✓")))
                        throw new AssertionError("Revoke");
                      d.press(45, "L", "");
                    }
                    case 112 -> d.press(16, "L", "");
                    case 113 -> {
                      shot(mc, "fabric-sizes");
                      d.press(15, "L", "");
                    }
                    case 114 -> {
                      if (!d.row(15).label().startsWith("✓"))
                        throw new AssertionError("Grant size");
                      d.press(15, "L", "");
                    }
                    case 115 -> d.press(45, "L", "");
                    case 116 -> d.press(20, "L", "");
                    case 117 -> {
                      shot(mc, "fabric-settle");
                      d.press(45, "L", "");
                    }
                    case 118 -> d.press(45, "L", "");
                    case 119 -> {
                      if (!d.players() || !d.text.equals("menupi"))
                        throw new AssertionError("Remember filter");
                      d.press(4, "SEARCH", "");
                    }
                    case 120 -> {
                      mc.options.guiScale().set(3);
                      mc.resizeGui();
                    }
                    case 121 -> {
                      shot(mc, "fabric-players-small");
                      if (d.serverPages > 1) d.press(51, "L", "");
                      else d.press(2, "L", "");
                    }
                    case 122 -> {
                      shot(mc, "fabric-next");
                      d.press(3, "SEARCH", "");
                    }
                    case 123 -> {
                      shot(mc, "fabric-trusted");
                      if (d.filter != 2) throw new AssertionError("Filter");
                      d.press(45, "L", "");
                    }
                    case 124 -> d.press(12, "L", "");
                    case 125 -> {
                      shot(mc, "fabric-spawn");
                      mc.options.guiScale().set(2);
                      mc.resizeGui();
                      d.onClose();
                      Link.send("MENU_MODE", "INVENTORY");
                      stage = 96;
                    }
                  }
                  step();
                }
                case 97 -> {
                  var settings = new Panel(null);
                  mc.gui.setScreen(settings);
                  settings.go(Panel.Tab.SETTINGS);
                  step();
                }
                case 98 -> {
                  shot(mc, "fabric-settings");
                  mc.gui.setScreen(null);
                  mc.getConnection().sendCommand("island menu");
                  step();
                }
                case 99 -> {
                  if (!(mc.gui.screen()
                      instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen))
                    return;
                  System.out.println("DOCK + SEARCH + ADMIN + INVENTORY OK");
                  mc.disconnectWithSavingScreen();
                  mc.stop();
                }
                case 90 -> {
                  if (!(mc.gui.screen() instanceof Workshop w)
                      || !w.spec.equals(deckTest.projects.getFirst()))
                    throw new AssertionError("Selected world");
                  for (var s : deckTest.projects.subList(1, 3))
                    if (java.nio.file.Files.exists(
                        mc.getLevelSource().getBaseDir().resolve(Preview.folder(s))))
                      throw new AssertionError("Extra world");
                  shot(mc, "ready-card");
                  System.out.println("CARDS FIRST + DELETE + RESTORE + ONE WORLD OK");
                  mc.disconnectWithSavingScreen();
                  mc.stop();
                }
                case 61 -> {
                  shot(mc, "creation");
                  home.go(Panel.Tab.GALLERY);
                  step();
                }
                case 62 -> {
                  shot(mc, "projects");
                  home.mouseScrolled(20, 50, 0, -1);
                  step();
                }
                case 63 -> {
                  shot(mc, "next-project");
                  home.draft(home.list.get(home.idx).s());
                  step();
                }
                case 64 -> {
                  shot(mc, "passport");
                  mc.gui.setScreen(home);
                  home.go(Panel.Tab.SETTINGS);
                  step();
                }
                case 65 -> {
                  shot(mc, "preferences");
                  mc.options.guiScale().set(3);
                  mc.resizeGui();
                  home.go(Panel.Tab.GALLERY);
                  step();
                }
                case 66 -> {
                  shot(mc, "compact");
                  home.go(Panel.Tab.NEW);
                  step();
                }
                case 67 -> {
                  shot(mc, "compact-new");
                  mc.options.guiScale().set(2);
                  mc.resizeGui();
                  mc.gui.setScreen(new Workshop(home));
                  step();
                }
                case 68 -> {
                  shot(mc, "workshop");
                  ((Workshop) mc.gui.screen()).generate();
                  step();
                }
                case 69 -> {
                  if (!(mc.gui.screen() instanceof HarbourConfirm)) throw new AssertionError();
                  shot(mc, "dialog");
                  step();
                }
                case 70 -> {
                  mc.gui.setScreen(new IslandDeck(home, java.util.List.of()));
                  step();
                }
                case 71 -> {
                  shot(mc, "deck");
                  mc.options.guiScale().set(3);
                  mc.resizeGui();
                  step();
                }
                case 72 -> {
                  shot(mc, "deck-small");
                  mc.options.guiScale().set(2);
                  mc.resizeGui();
                  mc.stop();
                }
                case 11 -> {
                  if (!(mc.gui.screen() instanceof Panel)) throw new AssertionError();
                  shot(mc, "local-home");
                  stage = 0;
                  System.out.println("LOGIN " + mc.getUser().getName());
                  Library.back =
                      new net.minecraft.client.multiplayer.ServerData(
                          "test",
                          "127.0.0.1:25632",
                          net.minecraft.client.multiplayer.ServerData.Type.OTHER);
                  Library.reconnect();
                  step();
                }
                case 1 -> {
                  if (Boolean.getBoolean("arch.structureTest") && time % 60 == 0)
                    System.out.println("CONNECT STATE " + mc.gui.screen() + " " + Link.online());
                  if (Link.online()
                      && mc.player != null
                      && (mc.gui.screen() == null
                          || Boolean.getBoolean("arch.structureTest") && time > 100)) {
                    if (System.getenv("ARCH_NET_PROJECT") != null) {
                      if (!Link.direct && !Link.regenerate)
                        throw new AssertionError("Transfer protocol missing");
                      if (Link.regenerate && tabTicks == 5) {
                        Link.send(
                            "RELIEF_BEGIN",
                            Spec.basic(42L, 150, "Legacy").encode(),
                            "4",
                            arch.Packs.PROFILE.fingerprint());
                      }
                      if (tabTicks++ < 85) return;
                      var path =
                          Library.dir.resolve(
                              java.util.UUID.fromString(System.getenv("ARCH_NET_PROJECT"))
                                  + ".relief");
                      try (var f =
                          new java.io.DataInputStream(java.nio.file.Files.newInputStream(path))) {
                        f.readUTF();
                        Workshop.openProject(new Panel(null), Spec.read(f.readUTF()));
                        stage = 13;
                        time = 0;
                        return;
                      } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                      }
                    }
                    if (Boolean.getBoolean("arch.structureTest")
                        && Integer.getInteger("arch.packtest", 0) == 1) {
                      if (tabTicks++ < 85) return;
                      var project =
                          Library.cards.stream()
                              .map(Library.Card::s)
                              .filter(
                                  s ->
                                      s.size() == 300
                                          && s.seed() == 42L
                                          && java.nio.file.Files.isRegularFile(Harvest.file(s)))
                              .findFirst()
                              .orElseThrow();
                      Workshop.openProject(new Panel(null), project);
                      stage = 13;
                      time = 0;
                      return;
                    }
                    if (Boolean.getBoolean("arch.structureTest")
                        && Integer.getInteger("arch.packtest", 0) == 0) {
                      if (!Link.structures) throw new AssertionError("Structures disabled");
                      try {
                        var s = Spec.basic(42L, 500, "Plains village");
                        byte[] raw = new byte[Relief.bytes(500)];
                        for (int i = 0; i < 500 * 500; i++) raw[2 * i] = 37;
                        var page = new Workshop(new Panel(null), s);
                        mc.gui.setScreen(page);
                        page.ready(
                            new Relief(s, raw), Relief.pack(raw), new Relief.Origin(1238, -458));
                        stage = 13;
                        time = 0;
                        return;
                      } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                      }
                    }
                    if (Boolean.getBoolean("arch.menuTest")) {
                      if (tabTicks++ < 205) return;
                      mc.getConnection().sendCommand("island menu");
                      stage = 91;
                      time = 0;
                      return;
                    }
                    if (Boolean.getBoolean("arch.ringTest")) {
                      mc.getConnection().sendCommand("island create");
                      stage = 76;
                      time = 0;
                      return;
                    }
                    if (tabTicks++ < (Boolean.getBoolean("arch.tabOnly") ? 380 : 210)) {
                      mc.options.keyPlayerList.setDown(true);
                      return;
                    }
                    shot(mc, "tab");
                    mc.options.keyPlayerList.setDown(false);
                    if (Boolean.getBoolean("arch.tabOnly")) {
                      mc.disconnectWithSavingScreen();
                      mc.stop();
                      return;
                    }
                    if (Boolean.getBoolean("arch.dock")) {
                      mc.getConnection().sendCommand("island menu");
                      stage = 20;
                      time = 0;
                      return;
                    }
                    home = new Panel(null);
                    mc.gui.setScreen(home);
                    stage = 12;
                    time = 0;
                  }
                }
                case 12 -> {
                  shot(mc, "home");
                  if (Boolean.getBoolean("arch.landing")) {
                    if (!Link.landing) throw new AssertionError();
                    if (Integer.getInteger("arch.packtest", 0) > 0) {
                      var w = new Workshop(home);
                      w.size = Spec.SIZES.indexOf(Integer.getInteger("arch.packtest"));
                      mc.gui.setScreen(w);
                      stage = 32;
                      time = 0;
                      return;
                    }
                    var project =
                        Library.cards.stream()
                            .map(Library.Card::s)
                            .filter(s -> java.nio.file.Files.isRegularFile(Harvest.file(s)))
                            .findFirst()
                            .orElseThrow();
                    Workshop.openProject(home, project);
                    stage = 13;
                    time = 0;
                    return;
                  }
                  c = new Charts(home, 0);
                  mc.gui.setScreen(c);
                  stage = 1;
                  step();
                }
                case 20, 21, 22 -> {
                  if (time < 48) return;
                  if (mc.gui.screen() == null) throw new AssertionError("Missing menu");
                  shot(mc, new String[] {"dock", "captain", "commons"}[stage - 20]);
                  mc.player.closeContainer();
                  mc.getConnection()
                      .sendCommand(
                          new String[] {"arch admin menu", "arch zone", "rc5probe"}[stage - 20]);
                  time = 0;
                  stage++;
                }
                case 23 -> {
                  if (time < 260) return;
                  shot(mc, "coast");
                  stage = 9;
                  time = 0;
                }
                case 32 -> {
                  shot(mc, "sizes");
                  ((Workshop) mc.gui.screen())
                      .openWorld(
                          Spec.basic(
                              Boolean.getBoolean("arch.structureTest") ? 42L : 1337L,
                              Integer.getInteger("arch.packtest"),
                              "Северный ветер"));
                  stage = 33;
                  time = 0;
                }
                case 33 -> {
                  if (mc.gui.screen()
                      instanceof net.minecraft.client.gui.screens.ConfirmScreen screen) {
                    for (var ch : screen.children())
                      if (ch instanceof net.minecraft.client.gui.components.Button b && b.active) {
                        b.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                        break;
                      }
                    stage = 30;
                    time = 0;
                  }
                }
                case 30 -> {
                  if (Boolean.getBoolean("arch.structureTest")
                      && Harvest.active != null
                      && Harvest.active.x != 952 - Harvest.active.n / 2) {
                    Harvest.active = new Harvest(Harvest.active.spec, 952, -328);
                  }
                  if (time % 100 == 0)
                    System.out.println(
                        "PACKSTATE "
                            + mc.gui.screen()
                            + " "
                            + Link.notice
                            + " "
                            + (Harvest.active != null ? Harvest.active.done : -1));
                  if (mc.gui.screen() instanceof Workshop w && w.relief != null) {
                    stage = 31;
                    time = 0;
                  }
                }
                case 31 -> {
                  shot(mc, "packtest");
                  if (Boolean.getBoolean("arch.landing")) {
                    ((Workshop) mc.gui.screen()).returnToServer();
                    stage = 13;
                    time = 0;
                  } else {
                    mc.disconnectWithSavingScreen();
                    mc.stop();
                  }
                }
                case 13 -> {
                  if (Boolean.getBoolean("arch.structureTest") && time % 60 == 0)
                    System.out.println(
                        "PROJECT STATE "
                            + mc.gui.screen()
                            + " "
                            + (mc.gui.screen() instanceof Workshop w ? w.message : ""));
                  if (mc.gui.screen() instanceof Workshop shop && shop.relief != null) {
                    shot(mc, "draft");
                    shop.confirm();
                    stage = 14;
                    time = 0;
                  }
                }
                case 14 -> {
                  if (mc.gui.screen()
                      instanceof net.minecraft.client.gui.screens.ConfirmScreen screen) {
                    for (var ch : screen.children())
                      if (ch instanceof net.minecraft.client.gui.components.Button b && b.active) {
                        b.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                        break;
                      }
                  } else if (mc.gui.screen() instanceof Charts chart
                      && chart.textureReady
                      && chart.age > 20) {
                    shot(mc, "landed");
                    c = chart;
                    c.primary();
                    stage = 8;
                    time = 0;
                  } else if (mc.gui.screen() instanceof Workshop shop) {
                    if (!shop.waiting) throw new AssertionError(shop.message);
                    if (shop.finalizing && galleryTicks++ == 2) shot(mc, "server-wait");
                  }
                }
                case 2 -> {
                  if (c.textureReady && time > 70 && galleryTicks == 0) {
                    shot(mc, "first-map");
                    c.keyPressed(new net.minecraft.client.input.KeyEvent(262, 0, 0));
                    galleryTicks++;
                  }
                  if (time > 110 && c.textureReady && galleryTicks == 1) {
                    shot(mc, "next-map");
                    if (c.rows.size() > 1 && c.selected != 1)
                      throw new AssertionError("Right arrow");
                    c.mouseScrolled(10, 100, 0, 1);
                    galleryTicks++;
                  }
                  if (time > 150 && c.textureReady && galleryTicks == 2) {
                    if (c.selected != 0) throw new AssertionError("Mouse wheel");
                    shot(mc, "choose");
                    if (Boolean.getBoolean("arch.galleryOnly")) {
                      mc.disconnectWithSavingScreen();
                      mc.stop();
                      return;
                    }
                    c.input.setValue("unlisted");
                    step();
                  }
                }
                case 3 -> {
                  shot(mc, "empty");
                  mc.getWindow().setWindowed(1920, 1080);
                  mc.options.guiScale().set(3);
                  mc.resizeGui();
                  c.change(2);
                  step();
                }
                case 4 -> {
                  shot(mc, "starter");
                  c.change(3);
                  c.load();
                  step();
                }
                case 5 -> {
                  if (c.textureReady) {
                    shot(mc, "starter-selection");
                    mc.getWindow().setWindowed(1600, 720);
                    mc.options.guiScale().set(3);
                    mc.resizeGui();
                    c.change(0);
                    step();
                  }
                }
                case 6 -> {
                  if (c.textureReady) {
                    shot(mc, "wide");
                    if (!Link.trip.isEmpty()) {
                      c.change(1);
                      step();
                      return;
                    }
                    String spec = c.focus[15].replace('~', '|');
                    c.primary();
                    step();
                  }
                }
                case 7 -> {
                  if (mc.gui.screen()
                      instanceof net.minecraft.client.gui.screens.ConfirmScreen screen) {
                    shot(mc, "confirm");
                    for (var ch : screen.children())
                      if (ch instanceof net.minecraft.client.gui.components.Button b && b.active) {
                        b.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                        break;
                      }
                    return;
                  }
                  if (!Link.trip.isEmpty()
                      && c.mode == 1
                      && c.textureReady
                      && c.focus != null
                      && c.age > 18) {
                    shot(mc, "journey");
                    c.primary();
                    step();
                  }
                }
                case 8 -> {
                  if (mc.gui.screen()
                      instanceof net.minecraft.client.gui.screens.ConfirmScreen screen) {
                    shot(mc, "warning");
                    for (var ch : screen.children())
                      if (ch instanceof net.minecraft.client.gui.components.Button b && b.active) {
                        b.onPress(new net.minecraft.client.input.KeyEvent(257, 0, 0));
                        break;
                      }
                    return;
                  }
                  if (time > 175 && Link.trip.size() == 10) {
                    shot(mc, "arrived");
                    System.out.println("TRIP " + Link.trip.get(3) + " at " + mc.player.position());
                    Link.send("JOURNEY", "travel", "confirm");
                    step();
                  }
                }
                case 9 -> {
                  mc.disconnectWithSavingScreen();
                  mc.stop();
                }
              }
            }
          });
  }
}
