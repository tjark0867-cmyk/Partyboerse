package de.partyboerse.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Verbindet Webserver und Spiel. Alles, was das Spiel anfasst, läuft auf genau einem Thread („loop“),
 * dadurch gibt es keine Wettläufe zwischen gleichzeitigen Käufen.
 */
public final class Hub implements WebServer.Handler {

  /** Liest Dateien aus assets/ (Android: AssetManager, PC: Ordner) */
  public interface Assets {
    byte[] read(String path) throws IOException;
  }

  public static final int PORT = 8080;

  private final Assets assets;
  private final File dataDir;
  private final WebServer server;
  private final ScheduledExecutorService loop = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "pb-game");
    t.setDaemon(true);
    return t;
  });
  private final Set<WebServer.Ws> conns = ConcurrentHashMap.newKeySet();
  private final Random random = new SecureRandom();
  private final List<Game.LibEvent> library;
  private final String hostKey;
  private Game game;

  private boolean dirty;
  private boolean broadcastScheduled;
  private boolean saveScheduled;
  private long lastBroadcast;
  private long lastNetCheck;
  private List<Map<String, Object>> net = new ArrayList<>();
  private String chosenIp;
  private volatile String joinUrl = "";

  public Hub(Assets assets, File dataDir) throws IOException {
    this.assets = assets;
    this.dataDir = dataDir;
    if (!dataDir.exists() && !dataDir.mkdirs()) throw new IOException("Kann Datenordner nicht anlegen");
    this.library = Library.parse(new String(assets.read("web/events.json"), StandardCharsets.UTF_8));
    this.hostKey = loadOrCreateKey();
    this.game = load();
    this.server = new WebServer(PORT, this);
  }

  public String hostKey() {
    return hostKey;
  }

  public String joinUrl() {
    return joinUrl;
  }

  public void start() throws IOException {
    server.start();
    loop.scheduleAtFixedRate(this::tick, 0, 250, TimeUnit.MILLISECONDS);
  }

  public void stop() {
    try {
      loop.submit(this::saveNow).get(3, TimeUnit.SECONDS);
    } catch (Exception ignored) {
      // egal
    }
    loop.shutdownNow();
    server.stop();
  }

  // ---------- Speichern ----------

  private File stateFile() {
    return new File(dataDir, "spielstand.json");
  }

  private Game load() {
    File f = stateFile();
    if (f.exists()) {
      try {
        String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        return Game.fromJson(Json.obj(s), library, random);
      } catch (Exception e) {
        // kaputte Datei → beiseitelegen und neu anfangen
        f.renameTo(new File(dataDir, "spielstand-kaputt-" + System.currentTimeMillis() + ".json"));
      }
    }
    return new Game(library, random);
  }

  private void saveNow() {
    saveScheduled = false;
    try {
      File tmp = new File(dataDir, "spielstand.tmp");
      byte[] data = Json.write(game.toJson()).getBytes(StandardCharsets.UTF_8);
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        out.write(data);
        out.getFD().sync();
      }
      if (!tmp.renameTo(stateFile())) {
        Files.copy(tmp.toPath(), stateFile().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        tmp.delete();
      }
    } catch (Exception ignored) {
      // nächster Versuch beim nächsten Speichern
    }
  }

  private String loadOrCreateKey() throws IOException {
    File f = new File(dataDir, "gastgeber-schluessel.txt");
    if (f.exists()) {
      String k = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
      if (k.length() >= 12) return k;
    }
    String abc = "abcdefghijkmnopqrstuvwxyz23456789";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 20; i++) sb.append(abc.charAt(random.nextInt(abc.length())));
    Files.write(f.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
    return sb.toString();
  }

  // ---------- Takt & Senden ----------

  private void tick() {
    try {
      long now = System.currentTimeMillis();
      game.tick(now);
      if (now - lastNetCheck > 8000) {
        lastNetCheck = now;
        refreshNet();
      }
      List<Map<String, Object>> fx = game.drainFx();
      if (!fx.isEmpty()) {
        sendFx(fx);
        dirty = true;
      }
      if (now - lastBroadcast > 5000) dirty = true;
      if (dirty) scheduleBroadcast();
    } catch (Throwable t) {
      t.printStackTrace();
    }
  }

  private void refreshNet() {
    List<Map<String, Object>> list = NetInfo.addresses();
    String before = joinUrl;
    net = list;
    String ip = null;
    for (Map<String, Object> a : list) if (a.get("ip").equals(chosenIp)) ip = chosenIp;
    if (ip == null && !list.isEmpty()) ip = (String) list.get(0).get("ip");
    joinUrl = ip == null ? "" : "http://" + ip + ":" + PORT + "/join?code=" + game.code;
    if (!joinUrl.equals(before)) dirty = true;
  }

  private void scheduleBroadcast() {
    if (broadcastScheduled) return;
    broadcastScheduled = true;
    loop.schedule(this::broadcast, 40, TimeUnit.MILLISECONDS);
  }

  private void changed() {
    dirty = true;
    scheduleBroadcast();
    if (!saveScheduled) {
      saveScheduled = true;
      loop.schedule(this::saveNow, 800, TimeUnit.MILLISECONDS);
    }
  }

  private void broadcast() {
    broadcastScheduled = false;
    dirty = false;
    long now = System.currentTimeMillis();
    lastBroadcast = now;
    Map<String, Object> pub = game.publicView(now);
    pub.put("joinUrl", joinUrl);
    String pubJson = Json.write(pub);
    String hostJson = null;
    for (WebServer.Ws ws : conns) {
      if (!ws.isOpen()) continue;
      StringBuilder sb = new StringBuilder(pubJson.length() + 600);
      sb.append("{\"type\":\"state\",\"pub\":").append(pubJson);
      if ("host".equals(ws.role)) {
        if (hostJson == null) {
          Map<String, Object> hv = game.hostView(now);
          hv.put("net", net);
          hv.put("chosenIp", chosenIp == null ? "" : chosenIp);
          hostJson = Json.write(hv);
        }
        sb.append(",\"host\":").append(hostJson);
      }
      Game.Player p = game.player(ws.playerId);
      if ("player".equals(ws.role) && p != null) sb.append(",\"me\":").append(Json.write(game.playerView(p, now)));
      sb.append('}');
      ws.send(sb.toString());
    }
  }

  private void sendFx(List<Map<String, Object>> fx) {
    String msg = Json.write(Json.m("type", "fx", "list", fx));
    for (WebServer.Ws ws : conns) ws.send(msg);
  }

  private void reply(WebServer.Ws ws, Map<String, Object> msg, Object rid) {
    if (rid != null) msg.put("rid", rid);
    ws.send(Json.write(msg));
  }

  // ---------- HTTP ----------

  @Override
  public WebServer.Response http(WebServer.Request r) {
    String path = r.path;
    try {
      if (path.equals("/") || path.equals("/index.html")) return WebServer.Response.redirect("/board");
      if (path.equals("/join") || path.equals("/spielen")) return page("web/player.html");
      if (path.equals("/board") || path.equals("/brett")) return page("web/board.html");
      if (path.equals("/host")) return page("web/host.html");
      if (path.equals("/health")) return WebServer.Response.text(200, "ok");
      if (path.equals("/qr.svg")) {
        String url = r.param("u");
        if (url == null || !url.startsWith("http://") || url.length() > 300) url = joinUrl;
        if (url.isEmpty()) url = "http://127.0.0.1:" + PORT + "/join";
        WebServer.Response resp = WebServer.Response.bytes("image/svg+xml", Qr.encode(url).toSvg().getBytes(StandardCharsets.UTF_8));
        resp.headers.put("Cache-Control", "no-store");
        return resp;
      }
      if (path.startsWith("/static/")) {
        String rel = path.substring("/static/".length());
        if (rel.contains("..") || rel.startsWith("/")) return WebServer.Response.text(403, "Nein");
        WebServer.Response resp = WebServer.Response.bytes(type(rel), assets.read("web/" + rel));
        resp.headers.put("Cache-Control", rel.startsWith("fonts/") ? "max-age=604800" : "no-cache");
        return resp;
      }
    } catch (IOException e) {
      return WebServer.Response.text(404, "Nicht gefunden");
    }
    return WebServer.Response.text(404, "Nicht gefunden");
  }

  private WebServer.Response page(String file) throws IOException {
    WebServer.Response r = WebServer.Response.bytes("text/html; charset=utf-8", assets.read(file));
    r.headers.put("Cache-Control", "no-cache");
    return r;
  }

  private static String type(String f) {
    String l = f.toLowerCase(Locale.ROOT);
    if (l.endsWith(".js")) return "text/javascript; charset=utf-8";
    if (l.endsWith(".css")) return "text/css; charset=utf-8";
    if (l.endsWith(".json")) return "application/json; charset=utf-8";
    if (l.endsWith(".svg")) return "image/svg+xml";
    if (l.endsWith(".png")) return "image/png";
    if (l.endsWith(".ttf")) return "font/ttf";
    if (l.endsWith(".otf")) return "font/otf";
    if (l.endsWith(".woff2")) return "font/woff2";
    if (l.endsWith(".html")) return "text/html; charset=utf-8";
    return "application/octet-stream";
  }

  // ---------- WebSocket ----------

  @Override
  public void wsOpen(WebServer.Ws ws, WebServer.Request r) {
    conns.add(ws);
  }

  @Override
  public void wsClose(WebServer.Ws ws) {
    conns.remove(ws);
    loop.execute(() -> {
      Game.Player p = game.player(ws.playerId);
      if (p != null) {
        boolean still = false;
        for (WebServer.Ws o : conns) if (o.isOpen() && p.id.equals(o.playerId)) still = true;
        p.connected = still;
        changed();
      }
    });
  }

  @Override
  public void wsText(WebServer.Ws ws, String text) {
    final Map<String, Object> msg;
    try {
      msg = Json.obj(text);
    } catch (RuntimeException e) {
      return;
    }
    loop.execute(() -> {
      try {
        handle(ws, msg);
      } catch (Throwable t) {
        t.printStackTrace();
        reply(ws, Json.m("type", "error", "msg", "Interner Fehler: " + t.getMessage()), msg.get("rid"));
      }
    });
  }

  private void handle(WebServer.Ws ws, Map<String, Object> m) {
    long now = System.currentTimeMillis();
    String t = Json.str(m, "t", "");
    Object rid = m.get("rid");
    if (t.equals("ping")) {
      reply(ws, Json.m("type", "pong", "now", now), rid);
      return;
    }
    if (t.equals("hello")) {
      hello(ws, m, rid, now);
      return;
    }
    String err;
    if (t.startsWith("h.")) {
      if (!"host".equals(ws.role)) {
        reply(ws, Json.m("type", "error", "msg", "Nur der Gastgeber darf das"), rid);
        return;
      }
      err = hostAction(t, m, now);
    } else {
      if (t.equals("join")) {
        join(ws, m, rid, now);
        return;
      }
      Game.Player p = game.player(ws.playerId);
      if (p == null) {
        reply(ws, Json.m("type", "error", "msg", "Bitte zuerst beitreten", "needJoin", true), rid);
        return;
      }
      if (t.equals("quote")) {
        Map<String, Object> q = game.quote(p, Json.str(m, "tile", ""), Json.bool(m, "buy", true), Json.bool(m, "yes", true), (int) Json.num(m, "n", 1), now);
        q.put("type", "quote");
        q.put("tile", Json.str(m, "tile", ""));
        reply(ws, q, rid);
        return;
      }
      err = playerAction(p, t, m, now);
    }
    if (err != null) reply(ws, Json.m("type", "error", "msg", err), rid);
    else reply(ws, Json.m("type", "ok", "t", t), rid);
    List<Map<String, Object>> fx = game.drainFx();
    if (!fx.isEmpty()) sendFx(fx);
    changed();
  }

  private void hello(WebServer.Ws ws, Map<String, Object> m, Object rid, long now) {
    String role = Json.str(m, "role", "board");
    if (role.equals("host")) {
      if (!hostKey.equals(Json.str(m, "key", ""))) {
        reply(ws, Json.m("type", "hello", "ok", false, "msg", "Falscher Gastgeber-Schlüssel"), rid);
        return;
      }
      ws.role = "host";
    } else if (role.equals("player")) {
      ws.role = "player";
      Game.Player p = game.byToken(Json.str(m, "token", ""));
      if (p != null) {
        ws.playerId = p.id;
        p.connected = true;
        reply(ws, Json.m("type", "hello", "ok", true, "player", p.id, "name", p.name), rid);
        changed();
        return;
      }
      reply(ws, Json.m("type", "hello", "ok", true, "needJoin", true, "code", game.code), rid);
      changed();
      return;
    } else {
      ws.role = "board";
    }
    reply(ws, Json.m("type", "hello", "ok", true), rid);
    changed();
  }

  private void join(WebServer.Ws ws, Map<String, Object> m, Object rid, long now) {
    String code = Json.str(m, "code", "").trim().toUpperCase(Locale.ROOT);
    if (!code.equals(game.code)) {
      reply(ws, Json.m("type", "error", "msg", "Falscher Party-Code – scanne den QR-Code am Brett nochmal"), rid);
      return;
    }
    String[] err = new String[1];
    Game.Player p = game.join(Json.str(m, "name", ""), now, err);
    if (p == null) {
      reply(ws, Json.m("type", "error", "msg", err[0]), rid);
      return;
    }
    ws.role = "player";
    ws.playerId = p.id;
    p.connected = true;
    reply(ws, Json.m("type", "joined", "token", p.token, "player", p.id, "name", p.name), rid);
    List<Map<String, Object>> fx = game.drainFx();
    if (!fx.isEmpty()) sendFx(fx);
    changed();
  }

  private String playerAction(Game.Player p, String t, Map<String, Object> m, long now) {
    String tile = Json.str(m, "tile", "");
    switch (t) {
      case "custom": return game.submitCustom(p, Json.str(m, "text", ""), (int) Json.num(m, "row", -1));
      case "customDelete": return game.deleteCustom(p, Json.str(m, "id", ""));
      case "trade": return game.trade(p, tile, Json.bool(m, "buy", true), Json.bool(m, "yes", true), (int) Json.num(m, "n", 1), now);
      case "pick": return game.pick(p, tile, now);
      case "report": return game.report(p, tile, now);
      case "vote": return game.castVote(p, Json.str(m, "vote", ""), Json.bool(m, "yes", false), now);
      case "bet": return game.finalBet(p, (int) Json.num(m, "choice", -1), Json.num(m, "amount", -1));
      default: return "Unbekannte Aktion";
    }
  }

  private String hostAction(String t, Map<String, Object> m, long now) {
    String tile = Json.str(m, "tile", "");
    switch (t) {
      case "h.settings": return game.updateSettings(m);
      case "h.start": return game.start(now);
      case "h.approve": return game.approveCustom(Json.str(m, "id", ""), Json.bool(m, "ok", true));
      case "h.rename": return game.rename(Json.str(m, "player", ""), Json.str(m, "name", ""));
      case "h.kick": {
        String id = Json.str(m, "player", "");
        String e = game.kick(id, now);
        if (e == null) {
          for (WebServer.Ws o : conns) {
            if (id.equals(o.playerId)) {
              o.send(Json.write(Json.m("type", "kicked")));
              o.playerId = null;
            }
          }
        }
        return e;
      }
      case "h.pause": return game.pause(Json.bool(m, "on", true), now);
      case "h.bell": return game.bellNow(now);
      case "h.resolve": return game.hostResolve(tile, Json.bool(m, "happened", true), now);
      case "h.cancel": return game.cancelTile(tile, now);
      case "h.decide": return game.hostDecide(Json.str(m, "vote", ""), Json.bool(m, "yes", false), now);
      case "h.close": return game.hostCloseTrading(now);
      case "h.question": return game.hostFinalQuestion(Json.str(m, "question", ""), Json.list(m, "answers"), now);
      case "h.closeBets": return game.hostCloseBets(now);
      case "h.answer": return game.hostFinalAnswer((int) Json.num(m, "index", -1), now);
      case "h.reveal": return game.revealNext(now);
      case "h.auto": return game.hostAutoReveal(Json.bool(m, "on", true), now);
      case "h.skipFinale": return game.hostSkipFinale(now);
      case "h.reset": {
        game.reset(now);
        refreshNet();
        return null;
      }
      case "h.net": {
        chosenIp = Json.str(m, "ip", null);
        refreshNet();
        return null;
      }
      default: return "Unbekannte Aktion";
    }
  }
}
