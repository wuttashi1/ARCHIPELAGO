package arch.client;

import static arch.client.Library.*;

import arch.*;
import java.util.*;
import java.util.stream.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.Component;

final class Panel extends Screen {
  enum Tab {
    HOME,
    MORE,
    GUIDE,
    NEW,
    GALLERY,
    COMPARE,
    PREVIEW,
    CATALOG,
    MAP,
    DETAILS,
    PROFILE,
    PROGRESS,
    ADMIN,
    CLAIM,
    SETTINGS,
    NOTES
  }

  Tab tab = Tab.HOME;
  final Screen parent;
  int x, y, idx, page, biome, profile, size, order, panX, panZ, zoom = 8, selected;
  static int[] waypoint;
  String q = "",
      filter = "ALL",
      result = "",
      name = tr("isleName"),
      seed = "",
      count = "3",
      params = "50,50,100,50,1,1,45";
  boolean starred, advanced;
  List<Card> list = List.of();

  record Icon(int slot, byte[] mask, net.minecraft.world.item.ItemStack stack, int rgb) {}

  List<Icon> icons = new ArrayList<>();
  List<String> info = new ArrayList<>();
  EditBox input;

  Panel(Screen parent) {
    super(Component.literal("ARCHIPELAGO"));
    this.parent = parent;
  }

  static String tr(String key) {
    return Component.translatable("arch." + key).getString();
  }

  void go(Tab t) {
    if (t == Tab.NEW && tab != Tab.NEW) Link.notice = "";
    selected = 0;
    tab = t;
    rebuildWidgets();
  }

  void act(Runnable r) {
    try {
      r.run();
    } catch (Exception e) {
      Link.notice = "! " + tr("invalid");
    }
  }

  int step, unit, bar, bodyW, menuLeft, menuTop, art;
  final List<EditBox> wells = new ArrayList<>();
  final net.minecraft.resources.Identifier texture =
      net.minecraft.resources.Identifier.parse("archipelago:gallery/relief");
  net.minecraft.resources.Identifier picture = texture;
  volatile UUID wanted;
  boolean uploaded;
  int measured, low, high;
  long changed;

  Button btn(int col, int row, int span, String label, Runnable task) {
    boolean main =
        label.equals(tr("makeCards"))
            || tab == Tab.GUIDE && span == 3
            || label.equals(tr("generate"))
            || label.equals(tr("confirm"))
            || label.equals(tr("surveyHere"))
            || label.equals(tr("publish"))
            || label.equals(tr("preview"))
            || label.equals(tr("waypoint"));
    var icon = span == 1 ? "" : symbol(label);
    if (font.width(label) > unit * span - 37) icon = "";
    return addRenderableWidget(
        new HarbourUI(
            x + col * unit,
            y + row * step,
            unit * span - 4,
            step - 3,
            label,
            icon,
            main,
            () -> act(task)));
  }

  String symbol(String s) {
    String[] keys = {
      "generate",
      "preview",
      "surveyHere",
      "publish",
      "passport",
      "compare",
      "overview",
      "favorites",
      "bounds",
      "home",
      "projects",
      "requests",
      "queue",
      "folder",
      "clear",
      "photo",
      "description",
      "profile",
      "waypoint",
      "catalog",
      "confirm",
      "rename",
      "flag",
      "color",
      "privacy",
      "member",
      "option",
      "motto",
      "select",
      "request"
    };
    String[] items = {
      "wheat",
      "spyglass",
      "map",
      "oak_boat",
      "writable_book",
      "bundle",
      "spyglass",
      "nether_star",
      "stick",
      "oak_door",
      "book",
      "paper",
      "clock_00",
      "book",
      "flint_and_steel",
      "painting",
      "feather",
      "name_tag",
      "compass_16",
      "book",
      "emerald",
      "name_tag",
      "feather",
      "cyan_dye",
      "iron_door",
      "totem_of_undying",
      "repeater",
      "paper",
      "emerald",
      "paper"
    };
    for (int i = 0; i < keys.length; i++) if (tr(keys[i]).equals(s)) return items[i];
    return "";
  }

  EditBox field(int col, int row, int span, String value, String hint) {
    var box =
        addRenderableWidget(
            HarbourUI.input(x + col * unit, y + row * step, unit * span - 4, step - 3, hint));
    wells.add(box);
    box.setMaxLength(220);
    box.setHint(Component.literal(hint));
    box.setValue(value);
    return box;
  }

  void confirm(String msg, Runnable r) {
    mc.gui.setScreen(
        new HarbourConfirm(
            ok -> {
              mc.gui.setScreen(this);
              if (ok) act(r);
            },
            Component.literal("ARCHIPELAGO"),
            Component.literal(msg)));
  }

  public void onClose() {
    if (tab == Tab.COMPARE) {
      go(Tab.GALLERY);
      return;
    }
    if (tab == Tab.PROFILE) {
      go(Tab.DETAILS);
      return;
    }
    if (tab == Tab.HOME) mc.gui.setScreen(parent);
    else go(Tab.HOME);
  }

  public boolean isPauseScreen() {
    return false;
  }

  void refresh(Wire w) {
    if (w.op().equals("CLAIM_PREPARE") && tab == Tab.CLAIM
        || (w.op().equals("HELLO") || w.op().equals("JOURNEY")) && tab == Tab.HOME)
      rebuildWidgets();
    if (Set.of("CATALOG_PAGE", "MAP_METADATA").contains(w.op())
        && (tab == Tab.CATALOG || tab == Tab.MAP)) {
      selected = 0;
      if (tab == Tab.MAP && panX == 0 && panZ == 0) {
        zoom = 4;
        for (var row : Link.rows) {
          var a = split(row);
          if (a[4].equals("?")) continue;
          int side = Integer.parseInt(a[3]),
              wx = Integer.parseInt(a[4]),
              wz = Integer.parseInt(a[5]);
          int range =
              Math.max(
                  Math.max(Math.abs(wx), Math.abs(wx + side)),
                  Math.max(Math.abs(wz), Math.abs(wz + side)));
          while (zoom < 4096 && range / zoom > step * 3 - 8) zoom *= 2;
        }
      }
      rebuildWidgets();
    }
    if (w.op().equals("ISLAND_DETAILS") && (tab == Tab.CATALOG || tab == Tab.MAP)) go(Tab.DETAILS);
    if (Set.of("REQUEST_STATUS", "ADMIN").contains(w.op())) go(Tab.NOTES);
    if (w.op().equals("JOB_STATUS") && w.fields().size() == 4 && w.get(1).equals("PUBLISHED"))
      waypoint = new int[] {Integer.parseInt(w.get(2)), Integer.parseInt(w.get(3))};
  }

  record Route(String label, String icon, Runnable open) {}

  int menuW, menuH, heroH;

  void deck() {
    mc.gui.setScreen(new IslandDeck(this, List.of()));
  }

  void command(String cmd) {
    if (mc.getConnection() == null) return;
    mc.gui.setScreen(null);
    mc.getConnection().sendCommand(cmd);
  }

  boolean settled() {
    return Link.online() && Link.trip.size() == 10;
  }

  boolean arrived() {
    return settled() && Boolean.parseBoolean(Link.trip.get(4));
  }

  void start() {
    if (preview()) Workshop.openProject(this, current);
    else if (settled()) {
      if (arrived()) command("island menu");
      else mc.gui.setScreen(new Charts(this, 1));
    } else if (Link.online() && !Link.landing && Link.natural)
      mc.gui.setScreen(new Charts(this, 0));
    else go(Tab.NEW);
  }

  String nextAction() {
    if (preview()) return tr("viewCard");
    if (settled()) return tr(arrived() ? "manage" : "getThere");
    return tr(Link.online() && !Link.landing && Link.natural ? "choose" : "workshop");
  }

  void home() {
    menuW = Math.min(326, width - 26);
    int line = Math.clamp((height - 78) / 4, 23, 30);
    heroH = Math.clamp(height - 4 * line - 35, 40, 82);
    menuH = heroH + 4 * line + 14;
    x = (width - menuW) / 2;
    y = (height - menuH) / 2;
    int col = (menuW - 20) / 2;
    addRenderableWidget(
        new HarbourUI(
            x + 8,
            y + heroH + line + 3,
            menuW - 16,
            line - 3,
            nextAction(),
            preview() ? "map" : settled() ? "oak_boat" : "wheat",
            true,
            this::start));
    for (int k = 0; k < 4; k++) {
      int j = k;
      String key =
          switch (j) {
            case 0 -> "projects";
            case 1 -> "guide";
            case 2 -> "more";
            default -> "settings";
          };
      String icon =
          switch (j) {
            case 0 -> "map";
            case 1 -> "book";
            case 2 -> "bundle";
            default -> "repeater";
          };
      addRenderableWidget(
          new HarbourUI(
              x + 8 + j % 2 * (col + 4),
              y + heroH + line * (2 + j / 2) + 3,
              col,
              line - 3,
              tr(key),
              icon,
              false,
              () -> {
                q = "";
                idx = page = 0;
                switch (j) {
                  case 0 -> deck();
                  case 1 -> go(Tab.GUIDE);
                  case 2 -> go(Tab.MORE);
                  default -> go(Tab.SETTINGS);
                }
              }));
    }
  }

  void more() {
    var routes = new ArrayList<Route>();
    if (preview()) routes.add(new Route(tr("viewTools"), "spyglass", () -> go(Tab.PREVIEW)));
    if (Link.online()) {
      routes.add(new Route(tr("manage"), "compass_16", () -> command("island menu")));
      if (Link.admin)
        routes.add(new Route(tr("adminDock"), "redstone", () -> command("arch admin menu")));
      if (Link.directoryUI)
        routes.add(new Route(tr("playerList"), "name_tag", () -> command("arch admin players")));
      if (Link.natural)
        routes.add(new Route(tr("choose"), "map", () -> mc.gui.setScreen(new Charts(this, 0))));
      if (Link.landing) routes.add(new Route(tr("workshop"), "wheat", () -> go(Tab.NEW)));
      routes.add(new Route(tr("journey"), "oak_boat", () -> mc.gui.setScreen(new Charts(this, 1))));
      routes.add(
          new Route(
              tr("mine"),
              "bundle",
              () -> {
                filter = "MINE";
                catalog(false);
              }));
      routes.add(
          new Route(
              tr("catalog"),
              "writable_book",
              () -> {
                filter = "ALL";
                catalog(false);
              }));
      routes.add(
          new Route(
              tr("map"),
              "compass_16",
              () -> {
                filter = "ALL";
                catalog(true);
              }));
      routes.add(
          new Route(
              tr("progress"),
              "experience_bottle",
              () -> {
                Link.send("ELIGIBILITY");
                go(Tab.PROGRESS);
              }));
      if (Link.starter)
        routes.add(new Route(tr("starter"), "bell", () -> mc.gui.setScreen(new Charts(this, 2))));
      if (Link.admin) routes.add(new Route(tr("adminTools"), "writable_book", () -> go(Tab.ADMIN)));
    }
    if (!Link.landing) routes.add(new Route(tr("new"), "feather", () -> go(Tab.NEW)));
    routes.add(
        new Route(
            tr("files"),
            "book",
            () -> {
              starred = false;
              go(Tab.GALLERY);
            }));
    routes.add(
        new Route(
            tr("favorites"),
            "nether_star",
            () -> {
              starred = true;
              go(Tab.GALLERY);
            }));
    routes.add(new Route(tr("settings"), "repeater", () -> go(Tab.SETTINGS)));
    if (mc.level == null && back != null)
      routes.add(
          new Route(
              tr("return") + " " + back.name,
              "ender_pearl",
              () -> confirm(tr("return"), Library::reconnect)));
    routes.add(new Route(tr("back"), "oak_door", this::onClose));
    int rows = (routes.size() + 1) / 2;
    menuW = Math.min(360, width - 22);
    int step = Math.clamp((height - 78) / rows, 21, 29);
    heroH = Math.clamp(height - rows * step - 26, 40, 84);
    menuH = heroH + rows * step + 8;
    x = (width - menuW) / 2;
    y = (height - menuH) / 2;
    int col = (menuW - 16) / 2;
    for (int j = 0; j < routes.size(); j++) {
      Route r = routes.get(j);
      boolean wide = j == routes.size() - 1 && j % 2 == 0;
      addRenderableWidget(
          new HarbourUI(
              x + 6 + (j % 2) * (col + 4),
              y + heroH + 5 + j / 2 * step,
              wide ? menuW - 12 : col,
              step - 3,
              r.label,
              r.icon,
              j == 0,
              () ->
                  act(
                      () -> {
                        q = "";
                        idx = page = 0;
                        r.open.run();
                      })));
    }
  }

  void drawHome(GuiGraphicsExtractor g) {
    HarbourUI.backdrop(g, width, height);
    HarbourUI.panel(g, x - 2, y - 2, menuW + 4, menuH + 4, 0xff386074, 0xff071925);
    if (tab == Tab.MORE) {
      HarbourUI.mast(g, x, y, menuW, heroH, tr("more"));
      return;
    }
    g.blit(HarbourUI.SCENE, x, y, x + menuW, y + heroH, 0, 1, 0, 1);
    String tip =
        preview()
            ? tr("tipPreview")
            : settled() ? tr(arrived() ? "tipOwner" : "tipArrival") : tr("tipNew");
    g.text(
        font,
        font.plainSubstrByWidth(tip, menuW - 18),
        x + 10,
        y + heroH + (menuH - heroH - 14) / 8 - 4,
        0xffc7e4eb,
        false);
    g.fill(x, y + heroH - 1, x + menuW, y + heroH, 0xff47898b);
    int mid = y + heroH / 2;
    g.pose().pushMatrix();
    g.pose().translate(x + 13, mid - 10);
    g.pose().scale(menuW < 330 ? 1.32f : 1.55f);
    g.text(font, "ARCHIPELAGO", 0, 0, 0xffffedc5);
    g.pose().popMatrix();
    g.text(
        font,
        preview() ? tr("explore") : Link.online() ? tr("onlinePort") : tr("localAtlas"),
        x + 14,
        mid + 7,
        0xff99ecdc);
  }

  protected void init() {
    wells.clear();
    step = Math.clamp((height - 74) / 9, 21, 28);
    unit = Math.clamp((width - 28) / 4, 75, 94);
    bodyW = unit * 4 - 4;
    int side = Math.min(9 * step - 3, width - bodyW - 44);
    art = (tab == Tab.GALLERY || tab == Tab.CLAIM) && side >= 145 && height >= 290 ? side : 0;
    bar = Math.clamp(height - 9 * step - 32, 18, 56);
    int panelWidth = bodyW + (art > 0 ? art + 8 : 0);
    menuLeft = (width - panelWidth) / 2;
    menuTop = (height - (9 * step + bar + 6)) / 2;
    x = menuLeft + (art > 0 ? art + 8 : 0);
    y = menuTop + bar + 6;
    if (tab != Tab.GALLERY && tab != Tab.CLAIM && tab != Tab.DETAILS) releaseImage();
    info.clear();
    icons.clear();
    if (tab == Tab.MORE) {
      more();
      return;
    }
    if (tab == Tab.HOME) {
      home();
      return;
    }
    btn(0, 8, 1, "‹ " + tr("back"), this::onClose);
    switch (tab) {
      case GUIDE -> btn(1, 8, 3, nextAction(), this::start);
      case NEW -> {
        var a = field(0, 1, 3, name, tr("name"));
        var b = field(3, 1, 1, count, "1–100");
        b.setMaxLength(3);
        a.setMaxLength(32);
        a.setResponder(v -> name = v);
        b.setResponder(v -> count = v);
        for (int i = 0; i < 6; i++) {
          int k = i, lo = bodyW * i / 6, hi = bodyW * (i + 1) / 6;
          addRenderableWidget(
              new HarbourUI(
                  x + lo,
                  y + 3 * step,
                  hi - lo - (i == 5 ? 0 : 3),
                  step - 3,
                  "" + Spec.SIZES.get(i),
                  "",
                  i == size,
                  () -> {
                    size = k;
                    rebuildWidgets();
                  }));
        }
        if (advanced) {
          var d = field(0, 5, 3, seed, tr("autoSeed"));
          d.setMaxLength(20);
          d.setResponder(v -> seed = v);
          btn(3, 5, 1, tr("random"), () -> d.setValue(""));
        }
        btn(
                    0,
                    6,
                    4,
                    tr("makeCards"),
                    () -> {
                      try {
                        int variants = Integer.parseInt(count);
                        if (variants < 1 || variants > 100) throw new NumberFormatException();
                      } catch (NumberFormatException e) {
                        Link.notice = tr("badCount");
                        return;
                      }
                      long key;
                      try {
                        key = seed.isBlank() ? new Random().nextLong() : Long.parseLong(seed);
                      } catch (NumberFormatException e) {
                        Link.notice = tr("badSeed");
                        return;
                      }
                      Spec s;
                      try {
                        s = Spec.basic(key, Spec.SIZES.get(size), name.strip());
                      } catch (IllegalArgumentException ex) {
                        Link.notice = tr("badName");
                        return;
                      }
                      Link.notice = "";
                      Expedition.prepare(this, s, Integer.parseInt(count));
                    })
                .active =
            !busy;
        btn(
            1,
            8,
            2,
            tr(advanced ? "hideSeed" : "setSeed"),
            () -> {
              advanced = !advanced;
              rebuildWidgets();
            });
        btn(3, 8, 1, tr("guide"), () -> go(Tab.GUIDE));
      }
      case GALLERY, CLAIM -> gallery();
      case PREVIEW -> {
        if (!preview() || current == null) break;
        idx = Math.max(0, cards.stream().map(Card::s).toList().indexOf(current));
        list = cards;
        btn(0, 0, 1, "←", () -> switchWorld(-1));
        btn(3, 0, 1, "→", () -> switchWorld(1));
        btn(1, 0, 2, current.name(), () -> mc.gui.setScreen(null));
        btn(0, 2, 2, tr("overview"), () -> local("tp @s ~ 200 ~ 0 85"));
        btn(2, 2, 2, tr("favorites"), () -> toggle(current));
        btn(0, 3, 1, "06:00", () -> local("time set day"));
        btn(1, 3, 1, "18:00", () -> local("time set sunset"));
        btn(2, 3, 1, "☀", () -> local("weather clear"));
        btn(3, 3, 1, "☂", () -> local("weather rain"));
        btn(0, 4, 2, tr("bounds"), () -> boundary(current.size()));
        btn(2, 4, 2, "+ 300", () -> boundary(current.size() + 600));
        btn(0, 5, 2, tr("passport"), () -> draft(current));
        btn(
            2,
            5,
            2,
            tr("select"),
            () -> {
              q = "";
              starred = false;
              order = 0;
              Workshop.openProject(this, current);
            });
        btn(
            0,
            6,
            2,
            tr("projects"),
            () -> {
              q = "";
              starred = false;
              deck();
            });
        btn(2, 6, 2, tr("home"), () -> go(Tab.HOME));
        btn(0, 7, 4, tr("surveyHere"), () -> Harvest.begin(current));
      }
      case CATALOG, MAP -> {
        input = field(0, 0, 2, q, tr("search"));
        btn(
            2,
            0,
            1,
            tr("find"),
            () -> {
              q = input.getValue();
              page = 0;
              catalog(tab == Tab.MAP);
            });
        btn(
            3,
            0,
            1,
            order == 0 ? "A–Z" : "↕",
            () -> {
              order = 1 - order;
              catalog(tab == Tab.MAP);
            });
        btn(
            1,
            8,
            1,
            "‹ " + page,
            () -> {
              page = Math.max(0, page - 1);
              catalog(tab == Tab.MAP);
            });
        btn(
            2,
            8,
            1,
            "›",
            () -> {
              page++;
              catalog(tab == Tab.MAP);
            });
        btn(3, 8, 1, tab == Tab.MAP ? tr("catalog") : tr("map"), () -> catalog(tab != Tab.MAP));
        if (tab == Tab.MAP) {
          btn(3, 1, 1, "+", () -> zoom = Math.max(1, zoom / 2));
          btn(3, 2, 1, "−", () -> zoom = Math.min(4096, zoom * 2));
          btn(3, 3, 1, "↑", () -> panZ -= zoom * 65);
          btn(3, 4, 1, "↓", () -> panZ += zoom * 65);
          btn(3, 5, 1, "←", () -> panX -= zoom * 65);
          btn(3, 6, 1, "→", () -> panX += zoom * 65);
          btn(
              3,
              7,
              1,
              "◎",
              () -> {
                panX = panZ = 0;
                zoom = 32;
              });
        } else {
          for (int j = 0; j < Link.rows.size(); j++) {
            var a = split(Link.rows.get(j));
            if (filter.equals("STAR") && !stars.contains(Link.server + a[0])) continue;
            var item =
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
                    net.minecraft.resources.Identifier.withDefaultNamespace(
                        a[6].toLowerCase(Locale.ROOT)));
            icons.add(
                new Icon(
                    j,
                    Base64.getDecoder().decode(a[17]),
                    new net.minecraft.world.item.ItemStack(item),
                    0xff000000 | Integer.parseInt(a[7], 16)));
            var b =
                btn(
                    j % 2 * 2,
                    1 + j / 2,
                    2,
                    font.plainSubstrByWidth(a[1] + " · " + a[3] + " · " + a[8], 102),
                    () -> Link.send("ISLAND_DETAILS", a[0]));
            b.setTooltip(Tooltip.create(Component.literal(a[1] + " · " + a[2] + " · " + a[9])));
          }
          btn(
              0,
              7,
              2,
              filter.equals("MINE")
                  ? tr("mine")
                  : filter.equals("RESIDENT")
                      ? tr("residents")
                      : filter.equals("STAR") ? tr("favorites") : tr("all"),
              () -> {
                filter =
                    filter.equals("ALL")
                        ? "MINE"
                        : filter.equals("MINE")
                            ? "RESIDENT"
                            : filter.equals("RESIDENT") ? "STAR" : "ALL";
                page = 0;
                catalog(false);
              });
        }
      }
      case DETAILS, PROFILE -> details();
      case PROGRESS -> {
        info.add(Link.status);
        btn(0, 4, 2, tr("requests"), () -> Link.send("REQUEST_STATUS"));
        btn(2, 4, 2, tr("queue"), () -> Link.send("JOB_STATUS"));
        if (!Link.job.isEmpty())
          btn(0, 5, 2, tr("cancel"), () -> Link.send("CLAIM_CANCEL", Link.job));
      }
      case ADMIN -> {
        input = field(0, 1, 4, "", tr("command"));
        btn(
            0,
            2,
            2,
            tr("confirm"),
            () -> {
              String v = input.getValue();
              confirm(v, () -> Link.send("ADMIN", v.split(" ")));
            });
        btn(2, 2, 2, tr("requests"), () -> Link.send("ADMIN", "request", "list"));
        btn(0, 3, 2, tr("queue"), () -> Link.send("ADMIN", "queue"));
        btn(2, 3, 2, tr("auditLog"), () -> Link.send("ADMIN", "audit"));
        btn(0, 4, 2, tr("photo"), () -> Link.send("ADMIN", "moderate", "list"));
        btn(2, 4, 2, tr("description"), () -> Link.send("ADMIN", "description", "list"));
      }
      case NOTES -> {
        info.addAll(Link.notes);
        btn(2, 8, 1, "↑", () -> selected = Math.max(0, selected - 1));
        btn(3, 8, 1, "↓", () -> selected = Math.min(100, selected + 1));
      }
      case SETTINGS -> {
        btn(
            0,
            4,
            4,
            "/island menu   ·   " + (fabricMenu ? "Fabric" : tr("classicMenu")),
            () -> {
              fabricMenu = !fabricMenu;
              save();
              if (Link.dockSupported) Link.send("MENU_MODE", fabricMenu ? "FABRIC" : "INVENTORY");
              rebuildWidgets();
            });
        if (Link.online()) {
          btn(0, 5, Link.admin ? 2 : 4, tr("manage"), () -> command("island menu"));
          if (Link.admin) btn(2, 5, 2, tr("adminDock"), () -> command("arch admin menu"));
        }
        btn(
            0,
            1,
            2,
            cacheMB + " MB",
            () -> {
              cacheMB = cacheMB >= 8192 ? 64 : cacheMB * 2;
              save();
              rebuildWidgets();
            });
        btn(2, 1, 2, tr("clear"), () -> confirm(tr("clear") + "?", () -> trim(true)));
        btn(
            0,
            2,
            4,
            tr("folder"),
            () -> net.minecraft.util.Util.getPlatform().openFile(dir.toFile()));
      }
      case COMPARE -> btn(1, 8, 2, tr("projects"), () -> go(Tab.GALLERY));
    }
  }

  void boundary(int span) {
    if (preview() && mc.getConnection() != null) {
      mc.getConnection().sendCommand("worldborder center ~ ~");
      local("worldborder set " + span);
    }
  }

  void local(String command) {
    if (preview() && mc.getConnection() != null) {
      mc.getConnection().sendCommand(command);
      mc.gui.setScreen(null);
    }
  }

  void switchWorld(int delta) {
    if (cards.size() < 2) return;
    var next = cards.get(Math.floorMod(idx + delta, cards.size())).s();
    confirm(tr("preview") + " · " + next.name() + " / " + next.seed(), () -> open(next));
  }

  void catalog(boolean map) {
    Link.rows = List.of();
    go(map ? Tab.MAP : Tab.CATALOG);
    Link.send(
        map ? "MAP_METADATA" : "CATALOG_PAGE", "" + page, filter, q, order == 1 ? "SIZE" : "NAME");
  }

  static String[] split(String row) {
    return row.split("\\|", -1);
  }

  void toggle(Spec s) {
    if (!favorites.add(s.id())) favorites.remove(s.id());
    save();
    rebuildWidgets();
  }

  void draft(Spec s) {

    mc.gui.setScreen(
        new Studio(
            this,
            new Passport.Data(
                s.name(),
                mc.getUser().getName(),
                s.id().toString(),
                "—",
                "⚑",
                "Tectonic · " + s.seed(),
                "26.2",
                s,
                true)));
  }

  void gallery() {
    var stream =
        cards.stream()
            .filter(
                c ->
                    (!starred || favorites.contains(c.s().id()))
                        && (c.label() + " " + c.s().name() + " " + c.s().seed())
                            .toLowerCase(Locale.ROOT)
                            .contains(q.toLowerCase(Locale.ROOT)));
    list =
        (order == 1
                ? stream.sorted(
                    Comparator.comparingInt(c -> c.map() == null ? 999 : -c.map().peak()))
                : stream)
            .toList();
    if (tab == Tab.GALLERY) {
      input = field(0, 0, 2, q, tr("search"));
      btn(
          2,
          0,
          1,
          tr("find"),
          () -> {
            idx = 0;
            q = input.getValue();
            rebuildWidgets();
          });
      btn(
          3,
          0,
          1,
          order == 1 ? "↑ Y" : tr("recent"),
          () -> {
            order = 1 - order;
            rebuildWidgets();
          });
    }
    if (list.isEmpty()) {
      releaseImage();
      return;
    }
    idx = Math.clamp(idx, 0, list.size() - 1);
    Spec s = list.get(idx).s();
    loadImage(list.get(idx));
    if (tab == Tab.CLAIM) {
      input = field(0, 5, 4, "", tr("reason"));
      var box = input;
      btn(0, 6, 2, tr("request"), () -> Link.send("REQUEST_SUBMIT", s.encode(), box.getValue()));
      boolean prepared = !Link.token.isEmpty() && Spec.hash(s.encode()).equals(Link.hash);
      btn(
                  2,
                  6,
                  2,
                  tr("confirm"),
                  () ->
                      confirm(
                          tr("months"),
                          () -> {
                            Link.send("CLAIM_CONFIRM", Link.token, Link.hash);
                            Link.token = "";
                          }))
              .active =
          prepared;
      btn(
          2,
          8,
          2,
          tr("cancel"),
          () -> {
            Link.send("CLAIM_CANCEL");
            Link.token = "";
            go(Tab.GALLERY);
          });
    } else {
      btn(
          0,
          5,
          1,
          "←",
          () -> {
            idx = Math.floorMod(idx - 1, list.size());
            rebuildWidgets();
          });
      btn(
          1,
          5,
          1,
          "→",
          () -> {
            idx = (idx + 1) % list.size();
            rebuildWidgets();
          });
      btn(2, 5, 1, favorites.contains(s.id()) ? "★" : "☆", () -> toggle(s));
      btn(
          3,
          5,
          1,
          "+ " + compare.size() + "/4",
          () -> {
            if (!compare.remove(s.id()) && compare.size() < 4) compare.add(s.id());
            rebuildWidgets();
          });
      btn(
          0,
          6,
          2,
          tr("preview"),
          () -> {
            if (mc.getCurrentServer() != null) confirm(tr("disconnect"), () -> open(s));
            else open(s);
          });
      btn(
                  2,
                  6,
                  2,
                  tr("publish"),
                  () -> {
                    Workshop.openProject(this, s);
                  })
              .active =
          Link.landing || !Link.online() && Library.back != null;
      btn(0, 7, 2, tr("passport"), () -> draft(s));
      btn(2, 7, 2, tr("compare"), () -> go(Tab.COMPARE)).active = compare.size() >= 2;
    }
  }

  void details() {
    if (Link.details.isEmpty()) return;
    var a = split(Link.details.get(0));
    if (tab == Tab.PROFILE) {
      var field = field(0, 0, 4, "", "Name / UUID MEMBER / COMPASS / PUBLIC …");
      String[] keys = {
        "rename", "description", "motto", "color", "flag", "privacy", "member", "option"
      };
      for (int j = 0; j < keys.length; j++) {
        String key = keys[j];
        btn(
            j % 2 * 2,
            1 + j / 2,
            2,
            tr(key),
            () -> {
              String value = field.getValue();
              if (key.equals("member")) {
                String[] pair = value.strip().split("\\s+");
                Link.send(
                    "MEMBERS_UPDATE",
                    a[0],
                    pair[0],
                    pair.length == 1 ? "MEMBER" : pair[1].toUpperCase(Locale.ROOT));
              } else Link.send("PROFILE_UPDATE", a[0], key, value);
            });
      }
      return;
    }
    UUID island = UUID.fromString(a[0]);
    if (Link.details.size() >= 3 && !island.equals(wanted)) {
      releaseImage();
      wanted = island;
      String chart = Link.details.get(2);
      worker.execute(
          () -> {
            try {
              int[] pixels = ChartArt.render(chart);
              mc.execute(
                  () -> {
                    if (mc.gui.screen() == this && island.equals(wanted) && !uploaded) {
                      picture = IslandDeck.upload(island, pixels);
                      uploaded = true;
                    }
                  });
            } catch (Exception e) {
              Library.error(e);
            }
          });
    }
    info.add(a[1]);
    info.add(
        a[3]
            + " × "
            + a[3]
            + (Link.details.size() > 4 ? "    ·    " + Link.details.get(4) + " m²" : ""));
    info.add(tr("creator") + "   " + a[2]);
    info.add(
        tr("residents")
            + "   "
            + (Link.details.size() > 3 && !Link.details.get(3).isBlank()
                ? Link.details.get(3)
                : "—"));
    if (!a[4].equals("?")) {
      int half = Integer.parseInt(a[3]) / 2;
      info.add(
          "X "
              + (Integer.parseInt(a[4]) + half)
              + "   Z "
              + (Integer.parseInt(a[5]) + half)
              + "   ·   "
              + tr(a[11]));
    }
    info.add(
        Arrays.stream(a[12].split(","))
            .map(id -> Component.translatable("biome.minecraft." + id).getString())
            .collect(Collectors.joining(", ")));
    info.add(a[15] + " " + a[16]);
    btn(
        0,
        5,
        2,
        tr("passport"),
        () -> {
          Spec spec = Link.details.get(1).isEmpty() ? null : Spec.read(Link.details.get(1));
          String date =
              java.time.Instant.ofEpochMilli(Long.parseLong(a[10])).toString().substring(0, 10);
          mc.gui.setScreen(
              new Studio(
                  this,
                  new Passport.Data(
                      a[1],
                      a[2],
                      a[0],
                      date,
                      a[6],
                      a[3] + " · " + a[13] + " · " + a[11],
                      a[16],
                      spec,
                      false)));
        });
    btn(2, 5, 2, tr("profile"), () -> go(Tab.PROFILE)).active =
        Set.of("OWNER", "ADMIN").contains(a[14]);
    btn(
                0,
                6,
                2,
                tr("waypoint"),
                () -> {
                  int n = Integer.parseInt(a[3]) / 2;
                  waypoint = new int[] {Integer.parseInt(a[4]) + n, Integer.parseInt(a[5]) + n};
                  panX = waypoint[0];
                  panZ = waypoint[1];
                  catalog(true);
                })
            .active =
        !a[4].equals("?");
    btn(
        2,
        6,
        2,
        stars.contains(Link.server + a[0]) ? "★" : "☆",
        () -> {
          if (!stars.add(Link.server + a[0])) stars.remove(Link.server + a[0]);
          save();
          rebuildWidgets();
        });
    btn(1, 8, 2, tr("catalog"), () -> catalog(false));
  }

  void mini(GuiGraphicsExtractor g, Card c, int left, int top) {
    if (c.map() == null) return;
    var pixels = c.map().pixels();
    for (int i = 0; i < 4096; i++) {
      int u = left + i % 64, v = top + i / 64;
      g.fill(u, v, u + 1, v + 1, pixels[i]);
    }
  }

  @Override
  public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean twice) {
    if (tab == Tab.MAP
        && event.x() >= x
        && event.x() < x + unit * 3 - 4
        && event.y() >= y + step
        && event.y() < y + 8 * step - 3) {
      int px = panX + ((int) event.x() - x - (unit * 3 - 4) / 2) * zoom,
          pz = panZ + ((int) event.y() - y - step * 9 / 2) * zoom;
      for (var row : Link.rows) {
        var a = split(row);
        if (a[4].equals("?")) continue;
        int n = Integer.parseInt(a[3]) / 2,
            xx = Integer.parseInt(a[4]) + n,
            zz = Integer.parseInt(a[5]) + n;
        if (Math.abs(xx - px) <= n + zoom * 3 && Math.abs(zz - pz) <= n + zoom * 3) {
          waypoint = new int[] {xx, zz};
          panX = xx;
          panZ = zz;
          Link.send("ISLAND_DETAILS", a[0]);
          return true;
        }
      }
      panX = px;
      panZ = pz;
      return true;
    }
    return super.mouseClicked(event, twice);
  }

  void map(GuiGraphicsExtractor g) {
    int l = x + (unit * 3 - 4) / 2, t = y + step * 9 / 2;
    g.enableScissor(x, y + step, x + unit * 3 - 4, y + 8 * step - 3);
    g.fill(x, y + step, x + unit * 3 - 4, y + 8 * step - 3, 0xff0a334c);
    for (String row : Link.rows) {
      var a = split(row);
      if (a[4].equals("?")) continue;
      int u = l + (Integer.parseInt(a[4]) - panX) / zoom,
          v = t + (Integer.parseInt(a[5]) - panZ) / zoom,
          n = Math.max(2, Integer.parseInt(a[3]) / zoom),
          b = Math.max(2, 32 / zoom);
      g.fill(u - b, v - b, u + n + b, v + n + b, 0x5577cbe8);
      g.outline(u - b, v - b, n + 2 * b, n + 2 * b, 0xff69c8e8);
      g.outline(u, v, n, n, 0xff7ec68d);
      byte[] mask = Base64.getDecoder().decode(a[17]);
      for (int j = 0; j < 256; j++)
        if ((mask[j >> 3] & (1 << (j & 7))) != 0) {
          int dx = u + j % 16 * n / 16, dz = v + j / 16 * n / 16;
          g.fill(dx, dz, dx + (n + 15) / 16, dz + (n + 15) / 16, 0xff76bd80);
        }
      g.text(font, a[1] + " · " + a[2], u, v - 10, 0xffffffff);
    }
    if (mc.player != null)
      g.text(
          font,
          "◆",
          l + (int) (mc.player.getX() - panX) / zoom,
          t + (int) (mc.player.getZ() - panZ) / zoom,
          0xffffbf46);
    g.disableScissor();
  }

  private void releaseImage() {
    wanted = null;
    if (uploaded) mc.getTextureManager().release(picture);
    picture = texture;
    uploaded = false;
    measured = 0;
  }

  public void removed() {
    releaseImage();
  }

  void loadImage(Card card) {
    var spec = card.s();
    if (spec.id().equals(wanted)) return;
    releaseImage();
    wanted = spec.id();
    changed = System.nanoTime();
    worker.execute(
        () -> {
          if (!spec.id().equals(wanted) || !java.nio.file.Files.isRegularFile(Harvest.file(spec)))
            return;
          try {
            var project = new Relief(spec, Relief.unpack(spec.size(), Harvest.read(spec)));
            var chart = project.map(new UUID(0, 0), 0, "", 0, 0, 63);
            var pixels = ChartArt.render(chart.chart());
            mc.execute(
                () -> {
                  if (mc.gui.screen() != this || !spec.id().equals(wanted) || uploaded) return;
                  int side = ChartArt.SIZE;
                  var img = new com.mojang.blaze3d.platform.NativeImage(side, side, false);
                  for (int i = 0; i < pixels.length; i++)
                    img.setPixel(i % side, i / side, pixels[i]);
                  mc.getTextureManager()
                      .register(
                          texture,
                          new net.minecraft.client.renderer.texture.DynamicTexture(
                              () -> "Archipelago gallery", img));
                  // Passports use opaque RGB. Composite the chart against the sea before export.
                  for (int i = 0; i < pixels.length; i++) {
                    int v = pixels[i], a = v >>> 24;
                    int r = ((v >> 16 & 255) * a + 10 * (255 - a)) / 255;
                    int g = ((v >> 8 & 255) * a + 51 * (255 - a)) / 255;
                    int b = ((v & 255) * a + 73 * (255 - a)) / 255;
                    pixels[i] = 0xff000000 | r << 16 | g << 8 | b;
                  }
                  Passport.remember(spec, pixels);
                  uploaded = true;
                  measured = project.area;
                  low = 63 + project.minY;
                  high = 63 + project.maxY;
                });
          } catch (Exception e) {
            mc.execute(
                () -> {
                  if (spec.id().equals(wanted)) Link.notice = tr("invalid");
                });
          }
        });
  }

  @Override
  public boolean mouseScrolled(double px, double py, double dx, double dy) {
    if (tab == Tab.GALLERY && list.size() > 1 && (dy != 0 || dx != 0)) {
      idx = Math.floorMod(idx + ((dy == 0 ? dx : dy) > 0 ? -1 : 1), list.size());
      rebuildWidgets();
      return true;
    }
    if (tab == Tab.MAP && dy != 0) {
      zoom = dy > 0 ? Math.max(1, zoom / 2) : Math.min(4096, zoom * 2);
      return true;
    }
    if (tab == Tab.NOTES && dy != 0) {
      selected = Math.clamp(selected + (dy > 0 ? -1 : 1), 0, 100);
      return true;
    }
    return false;
  }

  String heading() {
    return tr(
        switch (tab) {
          case NEW -> "stepOne";
          case GUIDE -> "guideTitle";
          case GALLERY -> starred ? "favorites" : "projects";
          case CLAIM -> "claim";
          case PROGRESS -> "progress";
          case MAP -> "map";
          case PROFILE -> "profile";
          case DETAILS -> "current";
          case ADMIN -> "admin";
          case CATALOG -> "catalog";
          case COMPARE -> "compare";
          case PREVIEW -> "preview";
          case SETTINGS -> "settings";
          case NOTES -> "notes";
          default -> "home";
        });
  }

  void galleryArt(GuiGraphicsExtractor g) {
    int u = art == 0 ? x : menuLeft,
        v = art == 0 ? y + step + 3 : y,
        side = art == 0 ? step * 4 - 10 : art;
    HarbourUI.panel(g, u, v, side, side, 0xff427881, 0xff0a3349);
    if (list.isEmpty()) {
      g.blit(
          HarbourUI.ISLAND,
          u + side / 2 - 16,
          v + side / 2 - 16,
          u + side / 2 + 16,
          v + side / 2 + 16,
          0,
          1,
          0,
          1);
      g.text(font, tr("emptyProjects"), x + (art == 0 ? side + 6 : 6), y + step * 2, 0xffb4d6df);
      return;
    }
    var c = list.get(idx);
    var s = c.s();
    if (uploaded) {
      double t = Math.min(1, (System.nanoTime() - changed) / 210000000.);
      int d = 2 + (int) (7 * (1 - t) * (1 - t));
      g.blit(texture, u + d, v + d, u + side - d, v + side - d, 0, 1, 0, 1);
    } else if (c.map() != null) {
      g.pose().pushMatrix();
      g.pose().translate(u + 2, v + 2);
      g.pose().scale((side - 4) / 64f);
      mini(g, c, 0, 0);
      g.pose().popMatrix();
    } else {
      int h = Math.min(side - 6, 46);
      g.blit(
          HarbourUI.ISLAND,
          u + (side - h) / 2,
          v + (side - h) / 2,
          u + (side + h) / 2,
          v + (side + h) / 2,
          0,
          1,
          0,
          1);
    }
    int tx = x + (art == 0 ? side + 7 : 0), ty = y + step + 3, tw = x + bodyW - tx;
    HarbourUI.panel(g, tx, ty, tw, step * 4 - 10, 0xff274f63, 0xff0c2739);
    int line = (4 * step - 21) / 4;
    String number = (idx + 1) + " / " + list.size();
    g.text(
        font,
        font.plainSubstrByWidth(s.name(), tw - font.width(number) - 22),
        tx + 8,
        ty + 7,
        0xffffda8e);
    g.text(font, number, tx + tw - 8 - font.width(number), ty + 7, 0xff78daca);
    String land =
        uploaded
            ? measured + " m²  ·  Y " + low + " – " + high
            : c.map() != null
                ? c.map().percent() + "%   ·   Y " + c.map().peak()
                : tr("needSurvey");
    String[] lines = {
      s.size() + " × " + s.size() + "   ·   Tectonic", land, tr("seed") + "  " + s.seed()
    };
    for (int j = 0; j < 3; j++)
      g.text(
          font,
          font.plainSubstrByWidth(lines[j], tw - 16),
          tx + 8,
          ty + 7 + (j + 1) * line,
          j == 2 ? 0xff84acbd : 0xffe6f4f3,
          false);
    if (tab == Tab.CLAIM)
      g.text(font, font.plainSubstrByWidth(tr("months"), bodyW), x, y + 7 * step + 4, 0xffffce82);
  }

  void label(GuiGraphicsExtractor g, String text, int row) {
    int yy = y + row * step + (step - 10) / 2;
    g.text(font, font.plainSubstrByWidth(text, bodyW), x + 2, yy, 0xff89dcd4, false);
    int end = x + font.width(text) + 10;
    if (end < x + bodyW) g.fill(end, yy + 4, x + bodyW, yy + 5, 0xff244659);
  }

  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    if (tab == Tab.HOME || tab == Tab.MORE) {
      drawHome(g);
      super.extractRenderState(g, mx, my, delta);
      return;
    }
    HarbourUI.backdrop(g, width, height);
    int w = x - menuLeft + bodyW;
    HarbourUI.panel(
        g, menuLeft - 7, menuTop - 3, w + 14, bar + step * 9 + 10, 0xff365d6d, 0xff071b2b);
    HarbourUI.mast(g, menuLeft - 4, menuTop, w + 8, bar, heading());
    for (EditBox box : wells) HarbourUI.well(g, box, step - 3);
    switch (tab) {
      case GUIDE -> {
        for (int i = 0; i < 4; i++) {
          int yy = y + 2 * i * step, sy = yy + step - 13;
          HarbourUI.panel(g, x, yy, bodyW, step * 2 - 4, 0xff234958, 0xff0c2739);
          g.text(font, "0" + (i + 1), x + 9, sy + 4, 0xffffda8e, false);
          g.fill(x + 28, sy, x + 29, sy + 18, 0xff326274);
          g.text(font, tr("guideHead" + i), x + 38, sy - 2, 0xff85e6ce, false);
          int ty = sy + 10;
          for (var line : font.split(Component.literal(tr("guideBody" + i)), bodyW - 46)) {
            g.text(font, line, x + 38, ty, 0xffd0e7ed, false);
            ty += 10;
          }
        }
      }
      case NEW -> {
        label(g, tr("name"), 0);
        g.fill(x + 3 * unit - 4, y, x + bodyW, y + step - 2, 0xff071b2b);
        g.text(font, tr("variants"), x + 3 * unit + 2, y + (step - 10) / 2, 0xff89dcd4, false);
        int n = Spec.SIZES.get(size);
        label(g, tr("sizes") + "   ·   " + n + " × " + n, 2);
        boolean locked =
            Link.online() && Link.landing && !Arrays.asList(Link.sizes.split(",")).contains("" + n);
        String hint = tr(locked ? "needSize" : n >= 1000 ? "largeHint" : "draftHint");
        label(g, advanced ? tr("autoSeed") : tr("firstStep"), 4);
        if (!advanced)
          g.text(
              font,
              font.plainSubstrByWidth(hint, bodyW),
              x + 2,
              y + 5 * step,
              locked ? 0xffffda8e : 0xffc1d9e3,
              false);
        String status =
            busy ? tr("preparing") : !Link.notice.isEmpty() ? Link.notice : tr("chooseThen");
        g.text(
            font,
            font.plainSubstrByWidth(status, bodyW - 4),
            x + 2,
            y + 7 * step + 4,
            Link.notice.isEmpty() ? 0xffa3c6d6 : 0xffffce82,
            false);
      }
      case GALLERY, CLAIM -> galleryArt(g);
      case PREVIEW -> {
        if (current != null)
          label(g, current.size() + " × " + current.size() + "   ·   Seed " + current.seed(), 1);
      }
      case ADMIN -> label(g, tr("command"), 0);
      case SETTINGS -> {
        label(g, tr("cache"), 0);
        label(g, tr("settingsMenu"), 3);
        label(g, tr("projects") + "   ·   " + cards.size(), 6);
        g.text(
            font,
            font.plainSubstrByWidth(dir.getFileName().toString(), bodyW),
            x,
            y + 7 * step,
            0xff85a8bb);
      }
      case COMPARE -> {
        int j = 0;
        for (Card c : cards)
          if (compare.contains(c.s().id())) {
            int u = x + unit * j++;
            HarbourUI.panel(g, u, y + 5, unit - 4, step * 7, 0xff2e5062, 0xff0c2b40);
            mini(g, c, u + (unit - 68) / 2, y + 12);
            g.text(
                font, font.plainSubstrByWidth(c.s().name(), unit - 10), u + 4, y + 86, 0xffffd78e);
            g.text(font, "" + c.s().size() + " × " + c.s().size(), u + 4, y + 103, 0xffeaf5f3);
            if (c.map() != null)
              g.text(font, c.map().percent() + "% ↑" + c.map().peak(), u + 4, y + 120, 0xff9fded6);
          }
      }
      case MAP -> map(g);
      case PROGRESS -> {
        info.clear();
        info.add(Link.status);
      }
      default -> {}
    }
    if (!info.isEmpty()) {
      int rows = (tab == Tab.DETAILS ? 5 : tab == Tab.PROGRESS ? 4 : 8) * step - 5;
      HarbourUI.panel(g, x, y, bodyW, rows, 0xff264557, 0xff0a2637);
      int offset = tab == Tab.DETAILS && uploaded ? rows : 0;
      if (offset != 0) {
        g.fillGradient(x + 2, y + 2, x + rows, y + rows - 2, 0xff0f4359, 0xff092c43);
        g.blit(picture, x + 3, y + 3, x + rows - 3, y + rows - 3, 0, 1, 0, 1);
      }
      int row = 0;
      for (var line : info)
        for (var seq : font.split(Component.literal(line), bodyW - 16 - offset)) {
          int r = row++ - (tab == Tab.NOTES ? selected : 0);
          if (r >= 0 && r * 13 + 16 <= rows)
            g.text(font, seq, x + 8 + offset, y + 6 + r * 13, r == 0 ? 0xffffda8e : 0xffc2e9ea);
        }
    }
    super.extractRenderState(g, mx, my, delta);
    for (Icon icon : icons) {
      int u = x + icon.slot % 2 * unit * 2 + 3,
          v = y + (icon.slot / 2 + 1) * step + (step - 19) / 2;
      g.fill(u, v, u + 16, v + 16, 0xff165471);
      for (int j = 0; j < 256; j++)
        if ((icon.mask[j >> 3] & (1 << (j & 7))) != 0)
          g.fill(u + j % 16, v + j / 16, u + j % 16 + 1, v + j / 16 + 1, icon.rgb);
      g.fakeItem(icon.stack, u + unit * 2 - 26, v);
    }
    if (tab != Tab.NEW && !Link.notice.isEmpty())
      g.centeredText(
          font,
          font.plainSubstrByWidth(Link.notice, width - 14),
          width / 2,
          height - 10,
          0xffffcb80);
  }
}
