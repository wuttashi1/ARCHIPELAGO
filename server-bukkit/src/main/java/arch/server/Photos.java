package arch.server;

import static arch.server.Archipelago.*;

import arch.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.entity.Player;

final class Photos {
  record Transfer(UUID island, String edition, Pictures.Upload upload) {}

  final Map<UUID, Transfer> pending = new HashMap<>();
  final Map<UUID, Long> cooldown = new HashMap<>();
  final Archipelago a;

  Photos(Archipelago app) {
    a = app;
  }

  void drop(UUID id) {
    pending.remove(id);
  }

  void clean() {
    pending.values().removeIf(t -> t.upload.expired());
    cooldown.values().removeIf(t -> t < System.currentTimeMillis());
  }

  void moderate(UUID id, String op) {
    require(Set.of("approve", "hide", "delete").contains(op));
    a.db.write(
        () -> {
          if (op.equals("delete")) a.db.sql("DELETE FROM assets WHERE id=?", id);
          else a.db.sql("UPDATE assets SET visible=? WHERE id=?", op.equals("approve") ? 1 : 0, id);
        },
        null);
  }

  List<String> handle(Player p, Wire w) {
    var uid = p.getUniqueId();
    var i = a.island(w.get(1));
    boolean owner = i.owner.equals(uid), mod = p.hasPermission("archipelago.admin.requests");
    require(a.visible(i, p) || mod);
    switch (w.get(0)) {
      case "list" ->
          a.db.readAssets(
              i.id,
              owner || mod,
              rows -> {
                if (p.isOnline()) a.send(p, new Wire(UUID.randomUUID(), "EDITIONS", rows));
              });
      case "thumb" ->
          a.db.thumb(
              i.id,
              UUID.fromString(w.get(2)),
              mod,
              data -> {
                if (p.isOnline() && (a.visible(i, p) || mod))
                  a.send(p, Wire.request("THUMB", data));
              });
      case "delete", "hide" -> {
        require(owner || mod);
        UUID asset = UUID.fromString(w.get(2));
        a.db.write(
            () ->
                a.db.sql(
                    (w.get(0).equals("delete")
                            ? "DELETE FROM assets"
                            : "UPDATE assets SET visible=0")
                        + " WHERE id=? AND island=?",
                    asset,
                    i.id),
            null);
      }
      case "begin" -> {
        require(
            owner
                && pending.size() < 12
                && !cooldown.containsKey(uid)
                && Set.of("FOUNDATION", "DEVELOPMENT", "SETTLEMENT", "ANNIVERSARY", "CURRENT")
                    .contains(w.get(2)));
        pending.put(
            uid,
            new Transfer(
                i.id, w.get(2), new Pictures.Upload(Integer.parseInt(w.get(3)), w.get(4))));
        cooldown.put(uid, System.currentTimeMillis() + 60000);
      }
      case "data" -> {
        var t = pending.get(uid);
        require(owner && t != null && i.id.equals(t.island));
        byte[] raw = t.upload.add(Integer.parseInt(w.get(2)), w.get(3));
        if (raw != null) {
          drop(uid);
          a.workers.execute(
              () -> {
                try {
                  var image = Pictures.decode(raw);
                  byte[] jpeg = Pictures.encode(Pictures.fit(image, 1920), true, .86f);
                  byte[] thumb = Pictures.encode(Pictures.fit(image, 128), true, .72f);
                  require(jpeg.length <= Pictures.CAP);
                  UUID id = UUID.randomUUID();
                  a.db.asset(
                      id,
                      i.id,
                      t.edition,
                      jpeg,
                      thumb,
                      ok -> a.tell(uid, "PHOTO", ok ? "PENDING" : "QUOTA", id.toString()));
                } catch (Exception e) {
                  a.main(() -> a.tell(uid, "PHOTO", "INVALID"));
                }
              });
        }
      }
      default -> throw new IllegalArgumentException();
    }
    return List.of("OK");
  }
}
