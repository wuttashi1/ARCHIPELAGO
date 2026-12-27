package arch.server;

import static arch.server.Ocean.*;

import arch.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

final class Ledger implements AutoCloseable {
  private final Connection db;

  boolean congested() {
    return queue.getQueue().size() > 64;
  }

  private final ThreadPoolExecutor queue =
      new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(512));
  private final ConcurrentLinkedQueue<Runnable> replies = new ConcurrentLinkedQueue<>();
  volatile Throwable error;
  final Map<UUID, Progress> players = new HashMap<>();
  final Map<UUID, Request> requests = new LinkedHashMap<>();
  final Deque<String> audit = new ArrayDeque<>();
  final UUID identity;
  final Map<UUID, String> pending = new HashMap<>();
  String worldId;
  final Map<UUID, String> names = new HashMap<>();

  final Map<UUID, Trip> journeys = new HashMap<>();
  final Map<UUID, String[]> ports = new HashMap<>();
  final Map<String, String> realms = new HashMap<>();
  final Map<UUID, List<Discovery.Area>> areas = new HashMap<>();
  final Map<UUID, int[]> jobs = new HashMap<>();

  record Trip(
      UUID island, String status, String op, boolean completed, int boat, boolean tracking) {
    Trip change(String st, String operation, boolean complete) {
      return new Trip(island, st, operation, complete, boat, tracking);
    }

    Trip boat(int b) {
      return new Trip(island, status, op, completed, b, tracking);
    }

    Trip track(boolean t) {
      return new Trip(island, status, op, completed, boat, t);
    }
  }

  void trip(UUID uid, Trip t, Runnable done) {
    journeys.put(uid, t);
    long now = System.currentTimeMillis();
    write(
        () -> {
          sql(
              "INSERT OR REPLACE INTO journeys VALUES(?,?,?,?,?,?,?)",
              uid,
              t.island,
              t.status,
              t.op,
              t.completed,
              t.boat,
              t.tracking);
          sql("INSERT INTO travel_log VALUES(?,?,?,?,?)", uid, t.op, now, t.status, t.island);
        },
        done);
  }

  List<byte[]> tiles(UUID w, String dim) throws SQLException {
    var list = new ArrayList<byte[]>();
    try (var q =
        db.prepareStatement(
            "SELECT idx,body FROM tiles WHERE world=? AND dimension=? ORDER BY idx")) {
      q.setString(1, w.toString());
      q.setString(2, dim);
      try (var r = q.executeQuery()) {
        while (r.next() && r.getInt(1) == list.size()) list.add(r.getBytes(2));
      }
    }
    return list;
  }

  void remember(UUID id, String nick) {
    names.put(id, nick);
    write(() -> sql("INSERT OR REPLACE INTO names VALUES(?,?)", id, nick), null);
  }

  static final class Progress {
    long seconds, last;
    final Set<Integer> grants = new TreeSet<>();
    final UUID id;

    Progress(UUID id) {
      this.id = id;
    }

    String grantText() {
      return String.join(",", grants.stream().map(String::valueOf).toList());
    }
  }

  record Request(
      UUID id,
      UUID owner,
      String nick,
      Spec spec,
      String reason,
      long seconds,
      long created,
      String status,
      String mod,
      String comment,
      long changed) {
    Request change(String state, String actor, String text) {
      return new Request(
          id,
          owner,
          nick,
          spec,
          reason,
          seconds,
          created,
          state,
          actor,
          text,
          System.currentTimeMillis());
    }
  }

  Progress player(UUID id) {
    return players.computeIfAbsent(id, Progress::new);
  }

  Ledger(Path dir, Ocean ocean) throws Exception {
    Files.createDirectories(dir);
    Class.forName("org.sqlite.JDBC");
    db = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("registry.db").toAbsolutePath());
    try (var st = db.createStatement()) {
      st.execute("PRAGMA journal_mode=WAL");
      st.execute("PRAGMA synchronous=FULL");
      try (var r = st.executeQuery("PRAGMA user_version")) {
        if (r.next() && r.getInt(1) > 2) throw new SQLException("future schema");
      }
      st.execute("CREATE TABLE IF NOT EXISTS meta(id TEXT PRIMARY KEY)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS islands(id TEXT PRIMARY KEY,owner TEXT,spec TEXT,x INTEGER,z"
              + " INTEGER,state TEXT,stamp INTEGER,name TEXT,description TEXT,motto TEXT,flag"
              + " TEXT,color TEXT,privacy TEXT,options TEXT,checkpoint INTEGER,failure TEXT)");
      st.execute("CREATE INDEX IF NOT EXISTS islands_owner ON islands(owner)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS members(island TEXT,user TEXT,role TEXT,PRIMARY"
              + " KEY(island,user))");
      st.execute(
          "CREATE TABLE IF NOT EXISTS players(id TEXT PRIMARY KEY,seconds INTEGER,last"
              + " INTEGER,grants TEXT)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS requests(id TEXT PRIMARY KEY,owner TEXT,nick TEXT,spec"
              + " TEXT,hash TEXT,reason TEXT,seconds INTEGER,created INTEGER,state TEXT,mod"
              + " TEXT,comment TEXT,changed INTEGER)");
      st.execute("CREATE INDEX IF NOT EXISTS by_owner ON requests(owner,state)");
      st.execute("CREATE TABLE IF NOT EXISTS audit(stamp INTEGER,entry TEXT)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS assets(id TEXT PRIMARY KEY,island TEXT,edition TEXT,stamp"
              + " INTEGER,visible INTEGER,image BLOB,thumb BLOB)");
      st.execute("CREATE TABLE IF NOT EXISTS binding(slot INTEGER PRIMARY KEY,uuid TEXT)");
      st.execute("CREATE TABLE IF NOT EXISTS names(id TEXT PRIMARY KEY,nick TEXT)");
      try (var r = st.executeQuery("SELECT uuid FROM binding")) {
        if (r.next()) worldId = r.getString(1);
      }
      try (var r = st.executeQuery("SELECT id,nick FROM names")) {
        while (r.next()) names.put(uuid(r, 1), r.getString(2));
      }
      st.execute("CREATE TABLE IF NOT EXISTS descriptions(island TEXT PRIMARY KEY,body TEXT)");
      try (var r = st.executeQuery("SELECT island,body FROM descriptions")) {
        while (r.next()) pending.put(uuid(r, 1), r.getString(2));
      }
      st.execute(
          "CREATE TABLE IF NOT EXISTS surveys(id TEXT PRIMARY KEY,world TEXT,dimension"
              + " TEXT,revision INTEGER,snapshot BLOB)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS realms(world TEXT PRIMARY KEY,dimension TEXT UNIQUE,seed"
              + " INTEGER,fingerprint TEXT)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS journeys(id TEXT PRIMARY KEY,island TEXT,status"
              + " TEXT,operation TEXT,completed INTEGER,boat INTEGER,tracking INTEGER)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS travel_log(id TEXT,operation TEXT,stamp INTEGER,status"
              + " TEXT,island TEXT)");
      st.execute("CREATE TABLE IF NOT EXISTS harbor(island TEXT PRIMARY KEY,spawn TEXT,port TEXT)");
      st.execute(
          "CREATE TABLE IF NOT EXISTS scan_jobs(world TEXT,dimension TEXT,x INTEGER,z"
              + " INTEGER,radius INTEGER,PRIMARY KEY(world,dimension))");
      st.execute(
          "CREATE TABLE IF NOT EXISTS tiles(world TEXT,dimension TEXT,idx INTEGER,body BLOB,PRIMARY"
              + " KEY(world,dimension,idx))");
      try (var r = st.executeQuery("SELECT * FROM realms")) {
        while (r.next())
          realms.put(r.getString(2), r.getString(1) + "/" + r.getLong(3) + "/" + r.getString(4));
      }
      try (var r = st.executeQuery("SELECT * FROM journeys")) {
        while (r.next())
          journeys.put(
              uuid(r, 1),
              new Trip(
                  r.getString(2) == null ? null : uuid(r, 2),
                  r.getString(3),
                  r.getString(4),
                  r.getBoolean(5),
                  r.getInt(6),
                  r.getBoolean(7)));
      }
      try (var r = st.executeQuery("SELECT * FROM harbor")) {
        while (r.next()) ports.put(uuid(r, 1), new String[] {r.getString(2), r.getString(3)});
      }
      try (var r = st.executeQuery("SELECT * FROM scan_jobs")) {
        while (r.next()) jobs.put(uuid(r, 1), new int[] {r.getInt(3), r.getInt(4), r.getInt(5)});
      }
      st.execute(
          "CREATE TABLE IF NOT EXISTS scan_queue(world TEXT,seq INTEGER,x INTEGER,z INTEGER,"
              + "radius INTEGER,PRIMARY KEY(world,seq))");
      try (var r = st.executeQuery("SELECT * FROM scan_queue ORDER BY seq")) {
        while (r.next())
          areas
              .computeIfAbsent(uuid(r, 1), k -> new ArrayList<>())
              .add(new Discovery.Area(r.getInt(3), r.getInt(4), r.getInt(5)));
      }
      st.execute("PRAGMA user_version=2");
      st.execute(
          "INSERT INTO meta SELECT '"
              + UUID.randomUUID()
              + "' WHERE NOT EXISTS(SELECT 1 FROM meta)");
      try (var r = st.executeQuery("SELECT * FROM meta")) {
        r.next();
        identity = uuid(r, 1);
      }
      try (var r =
          st.executeQuery("SELECT islands.*,snapshot FROM islands LEFT JOIN surveys USING(id)")) {
        while (r.next()) {
          if (r.getBytes(17) == null)
            throw new SQLException("Legacy geography. Use a new world and --import-profiles");
          var i = new Island(uuid(r, 2), Survey.decode(r.getBytes(17)), r.getString(6));
          if (!i.id.equals(uuid(r, 1))) throw new SQLException("Invalid island key");
          i.date = r.getLong(7);
          i.name = r.getString(8);
          i.description = r.getString(9);
          i.motto = r.getString(10);
          i.flag = r.getString(11);
          i.color = r.getString(12);
          i.privacy = r.getString(13);
          if (!r.getString(14).isEmpty()) i.options.addAll(List.of(r.getString(14).split(",")));
          ocean.register(i);
        }
      }
      try (var r = st.executeQuery("SELECT * FROM members")) {
        while (r.next()) ocean.all.get(uuid(r, 1)).members.put(uuid(r, 2), r.getString(3));
      }
      try (var r = st.executeQuery("SELECT * FROM players")) {
        while (r.next()) {
          Progress p = player(uuid(r, 1));
          p.seconds = r.getLong(2);
          p.last = r.getLong(3);
          if (!r.getString(4).isBlank())
            for (String g : r.getString(4).split(",")) p.grants.add(Integer.valueOf(g));
        }
      }
      for (UUID u : players.keySet())
        journeys.putIfAbsent(u, new Trip(null, "REVOKED", "legacy", false, 2, false));
      try (var r = st.executeQuery("SELECT * FROM requests")) {
        while (r.next())
          requests.put(
              uuid(r, 1),
              new Request(
                  uuid(r, 1),
                  uuid(r, 2),
                  r.getString(3),
                  Spec.read(r.getString(4)),
                  r.getString(6),
                  r.getLong(7),
                  r.getLong(8),
                  r.getString(9),
                  r.getString(10),
                  r.getString(11),
                  r.getLong(12)));
      }
      try (var r = st.executeQuery("SELECT entry FROM audit ORDER BY rowid DESC LIMIT 20")) {
        while (r.next()) audit.add(r.getString(1));
      }
      st.executeUpdate(
          "UPDATE islands SET state='CANCELLED',failure='restart' WHERE state='RESERVED'");
      st.executeUpdate(
          "UPDATE islands SET state='FAILED',failure='quarantine after restart' WHERE state IN"
              + " ('GENERATING','READY')");
    }
  }

  static UUID uuid(ResultSet r, int col) throws SQLException {
    return UUID.fromString(r.getString(col));
  }

  interface Work {
    void run() throws Exception;
  }

  void write(Work task, Runnable done) {
    try {
      queue.execute(
          () -> {
            if (error != null) return;
            try {
              db.setAutoCommit(false);
              task.run();
              db.commit();
              if (done != null) replies.add(done);
            } catch (Throwable ex) {
              error = ex;
              try {
                db.rollback();
              } catch (SQLException ignored) {
              }
            }
          });
    } catch (RejectedExecutionException e) {
      error = e;
    }
  }

  void tick() {
    for (int i = 0; i < 32; i++) {
      Runnable r = replies.poll();
      if (r == null) return;
      r.run();
    }
  }

  void sql(String query, Object... a) throws SQLException {
    try (var st = db.prepareStatement(query)) {
      for (int j = 0; j < a.length; j++)
        st.setObject(j + 1, a[j] instanceof UUID ? a[j].toString() : a[j]);
      st.executeUpdate();
    }
  }

  void save(Progress p) {
    long seconds = p.seconds, last = p.last;
    String grants = p.grantText();
    write(
        () -> sql("INSERT OR REPLACE INTO players VALUES(?,?,?,?)", p.id, seconds, last, grants),
        null);
  }

  void request(Request r) {
    requests.put(r.id, r);
    write(() -> put(r), null);
  }

  void put(Request r) throws SQLException {
    sql(
        "INSERT OR REPLACE INTO requests VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
        r.id,
        r.owner,
        r.nick,
        r.spec.encode(),
        Spec.hash(r.spec.encode()),
        r.reason,
        r.seconds,
        r.created,
        r.status,
        r.mod,
        r.comment,
        r.changed);
  }

  void log(String entry) {
    long now = System.currentTimeMillis();
    audit.addFirst(entry);
    if (audit.size() > 20) audit.removeLast();
    write(() -> sql("INSERT INTO audit VALUES(?,?)", now, entry), null);
  }

  void checkpoint(
      Island i, String state, int count, String reason, Request consume, Runnable done) {
    Object[] args = {
      i.id,
      i.owner,
      i.spec.encode(),
      i.box.x(),
      i.box.z(),
      state,
      i.date,
      i.name,
      i.description,
      i.motto,
      i.flag,
      i.color,
      i.privacy,
      String.join(",", i.options),
      count,
      reason
    };
    write(
        () -> {
          sql(
              "INSERT OR REPLACE INTO surveys VALUES(?,?,?,?,?)",
              i.id,
              i.survey.world(),
              i.survey.dimension(),
              i.survey.revision(),
              i.survey.encode());
          if (state.equals("STARTER"))
            sql("UPDATE islands SET state='RETIRED' WHERE state='STARTER' AND id<>?", i.id);
          sql("INSERT OR REPLACE INTO islands VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", args);
          if (consume != null) put(consume);
          if (state.equals("PUBLISHED") && count == 9 && !i.owner.equals(SYSTEM)) {
            sql(
                "INSERT INTO players VALUES(?,0,?,'') ON CONFLICT(id) DO UPDATE SET"
                    + " last=excluded.last",
                i.owner,
                args[6]);
            sql("UPDATE journeys SET island=?,tracking=1 WHERE id=?", i.id, i.owner);
          }
        },
        done);
  }

  void members(Island i, UUID user, String role) {
    members(i, user, role, null);
  }

  void members(Island i, UUID user, String role, Runnable committed) {
    write(
        () -> {
          if (role.equals("VISITOR"))
            sql("DELETE FROM members WHERE island=? AND user=?", i.id, user);
          else sql("INSERT OR REPLACE INTO members VALUES(?,?,?)", i.id, user, role);
        },
        committed);
  }

  void moderation(Consumer<List<String>> callback) {
    var rows = new ArrayList<String>();
    write(
        () -> {
          try (var st = db.createStatement();
              var r =
                  st.executeQuery(
                      "SELECT id,island,edition FROM assets WHERE visible=0 ORDER BY stamp DESC"
                          + " LIMIT 10")) {
            while (r.next()) rows.add(r.getString(1) + " " + r.getString(2) + " " + r.getString(3));
          }
        },
        () -> callback.accept(rows));
  }

  void readAssets(UUID island, boolean hidden, Consumer<List<String>> callback) {
    var rows = new ArrayList<String>();
    write(
        () -> {
          try (var st =
              db.prepareStatement(
                  "SELECT id,edition,stamp,visible FROM assets WHERE island=? AND (visible=1 OR ?)"
                      + " ORDER BY stamp DESC LIMIT 20")) {
            st.setString(1, island.toString());
            st.setInt(2, hidden ? 1 : 0);
            try (var r = st.executeQuery()) {
              while (r.next())
                rows.add(
                    r.getString(1) + " " + r.getString(2) + " " + r.getLong(3) + " " + r.getInt(4));
            }
          }
        },
        () -> callback.accept(rows));
  }

  void asset(
      UUID id, UUID island, String edition, byte[] image, byte[] thumb, Consumer<Boolean> done) {
    boolean[] saved = {false};
    write(
        () -> {
          try (var st = db.prepareStatement("SELECT count(*),sum(island=?) FROM assets")) {
            st.setString(1, island.toString());
            try (var r = st.executeQuery()) {
              r.next();
              if (r.getLong(1) >= 1000 || r.getInt(2) >= 20) return;
            }
          }
          sql(
              "INSERT INTO assets VALUES(?,?,?,?,0,?,?)",
              id,
              island,
              edition,
              System.currentTimeMillis(),
              image,
              thumb);
          saved[0] = true;
        },
        () -> done.accept(saved[0]));
  }

  void thumb(UUID island, UUID id, boolean staff, Consumer<String> send) {
    String[] result = {""};
    write(
        () -> {
          try (var st =
              db.prepareStatement(
                  "SELECT thumb FROM assets WHERE id=? AND island=? AND (visible=1 OR ?)")) {
            st.setString(1, id.toString());
            st.setString(2, island.toString());
            st.setInt(3, staff ? 1 : 0);
            try (var r = st.executeQuery()) {
              if (r.next()) result[0] = Base64.getEncoder().encodeToString(r.getBytes(1));
            }
          }
        },
        () -> send.accept(result[0]));
  }

  public void close() throws Exception {
    queue.shutdown();
    if (queue.awaitTermination(15, TimeUnit.SECONDS)) db.close();
  }
}
