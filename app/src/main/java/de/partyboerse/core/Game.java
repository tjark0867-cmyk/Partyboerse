package de.partyboerse.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Die komplette Spiellogik von Partybörse. Nicht thread-sicher: wird nur aus einem einzigen
 * Spiel-Thread benutzt (siehe Hub). Alle Zeiten sind absolute Millisekunden (System-Uhr),
 * damit ein gespeicherter Spielstand nach einem Neustart einfach weiterläuft.
 */
public final class Game {

  // ---------- Konstanten ----------

  public static final String[][] CATEGORIES = {
    {"getraenke", "Getränke & Snacks"},
    {"musik", "Musik & Tanz"},
    {"peinlich", "Peinlich"},
    {"drama", "Liebe & Drama"},
    {"handy", "Handy & Social Media"},
    {"ueberraschung", "Überraschung"},
  };
  public static final String CUSTOM_CAT = "eure";
  public static final String CUSTOM_NAME = "Eure Ereignisse";
  public static final int ROWS = 5;
  public static final int COLS = 5;
  public static final int MIN_PLAYERS = 3;
  public static final int MAX_PLAYERS = 16;
  public static final int MAX_CUSTOM_PER_PLAYER = 3;

  public static final String LOBBY = "lobby";
  public static final String RUNNING = "running";
  public static final String CLOSED = "closed";
  public static final String FINALE_BET = "finale_bet";
  public static final String FINALE_WAIT = "finale_wait";
  public static final String FINALE_REVEAL = "finale_reveal";
  public static final String ENDED = "ended";

  public static final String HIDDEN = "hidden";
  public static final String OPEN = "open";
  public static final String VOTING = "voting";
  public static final String HAPPENED = "happened";
  public static final String NOT_HAPPENED = "not_happened";
  public static final String CANCELLED = "cancelled";

  // ---------- Daten ----------

  public static final class Settings {
    public long startCapital = 1000;
    public int durationMin = 180;
    public int bellMin = 10;
    public boolean family = false;
    public double liquidity = 20;
    public int maxShares = 25;
    public int pickSeconds = 45;
    public int firstBuySeconds = 15;
    public int voteSeconds = 30;
    public int penalty = 20;
    public int closeBeforeMin = 10;
  }

  public static final class Position {
    public int yes;
    public int no;
    public long costYes;
    public long costNo;
    public long procYes;
    public long procNo;

    long invested() {
      return costYes + costNo - procYes - procNo;
    }
  }

  public static final class Player {
    public String id;
    public String name;
    public String token;
    public long cash;
    public long startCash;
    public int color;
    public long joinedAt;
    public transient boolean connected;
    public Map<String, Position> pos = new LinkedHashMap<>();
    public int hits;
    public int falseReports;
    public int picks;
    public long lastPickAt;
    public long biggestLoss;
    public int prevRank;
    public List<Map<String, Object>> settled = new ArrayList<>();
    public Long cashBeforeFinale;
  }

  public static final class Tile {
    public String id;
    public int col;
    public int row;
    public String category;
    public String text;
    public List<String> subjects = new ArrayList<>();
    public String special = "";
    public String state = HIDDEN;
    public long openedAt;
    public String openedBy;
    public long firstBuyUntil;
    public double qYes;
    public double qNo;
    public List<long[]> history = new ArrayList<>();
    public long resolvedAt;
    public long lastEilAt;
    public boolean custom;
  }

  public static final class Vote {
    public String id;
    public String tileId;
    public String reporterId;
    public long endsAt;
    public Map<String, Boolean> votes = new LinkedHashMap<>();
    public List<String> eligible = new ArrayList<>();
    public boolean needsHost;
  }

  public static final class Custom {
    public String id;
    public String playerId;
    public String text;
    public int row;
    public String status = "pending";
  }

  public static final class News {
    public long id;
    public long t;
    public String kind;
    public String text;
  }

  public static final class Finale {
    public String question = "";
    public List<String> answers = new ArrayList<>();
    public Map<String, long[]> bets = new LinkedHashMap<>(); // playerId → {choice, amount}
    public int correct = -1;
    public List<String> order = new ArrayList<>();
    public int revealed;
    public long nextRevealAt;
    public boolean auto = true;
  }

  public static final class LibEvent {
    public final String cat;
    public final int row;
    public final boolean family;
    public final String text;

    public LibEvent(String cat, int row, boolean family, String text) {
      this.cat = cat;
      this.row = row;
      this.family = family;
      this.text = text;
    }

    int placeholders() {
      if (text.contains("{Spieler2}")) return 2;
      return text.contains("{Spieler}") ? 1 : 0;
    }
  }

  public Settings settings = new Settings();
  public String phase = LOBBY;
  public String partyName = "Partybörse";
  public String code;
  public long startedAt;
  public long endsAt;
  public long closeAt;
  public long nextBellAt;
  public boolean paused;
  public long pausedAt;
  public String pickerId;
  public long pickDeadline;
  public List<String> categories = new ArrayList<>();
  public List<Tile> tiles = new ArrayList<>();
  public List<Player> players = new ArrayList<>();
  public List<Vote> votes = new ArrayList<>();
  public List<Custom> customs = new ArrayList<>();
  public List<News> news = new ArrayList<>();
  public Finale finale = new Finale();
  public Map<String, Object> results;
  public long rankSnapAt;
  public long seq = 1;

  private final List<LibEvent> library;
  private final Random random;
  /** Effekte für Brett/Handys (Sound, Animation) – vom Hub nach jeder Aktion abgeholt */
  private final List<Map<String, Object>> fx = new ArrayList<>();

  public Game(List<LibEvent> library, Random random) {
    this.library = library;
    this.random = random;
    this.code = randomCode(4);
  }

  // ---------- Hilfen ----------

  private String nextId(String prefix) {
    return prefix + (seq++);
  }

  public String randomCode(int n) {
    String abc = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < n; i++) sb.append(abc.charAt(random.nextInt(abc.length())));
    return sb.toString();
  }

  private String randomToken() {
    String abc = "abcdefghijkmnopqrstuvwxyz23456789";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 24; i++) sb.append(abc.charAt(random.nextInt(abc.length())));
    return sb.toString();
  }

  public List<Map<String, Object>> drainFx() {
    List<Map<String, Object>> out = new ArrayList<>(fx);
    fx.clear();
    return out;
  }

  private void emit(String kind, Object... kv) {
    Map<String, Object> m = Json.m(kv);
    m.put("kind", kind);
    fx.add(m);
  }

  private void addNews(long now, String kind, String text) {
    News n = new News();
    n.id = seq++;
    n.t = now;
    n.kind = kind;
    n.text = text;
    news.add(n);
    while (news.size() > 40) news.remove(0);
  }

  public Player player(String id) {
    if (id == null) return null;
    for (Player p : players) if (p.id.equals(id)) return p;
    return null;
  }

  public Player byToken(String token) {
    if (token == null) return null;
    for (Player p : players) if (p.token.equals(token)) return p;
    return null;
  }

  public Tile tile(String id) {
    if (id == null) return null;
    for (Tile t : tiles) if (t.id.equals(id)) return t;
    return null;
  }

  private Vote voteOnTile(String tileId) {
    for (Vote v : votes) if (v.tileId.equals(tileId)) return v;
    return null;
  }

  public Vote vote(String id) {
    for (Vote v : votes) if (v.id.equals(id)) return v;
    return null;
  }

  public static String categoryName(String id) {
    if (CUSTOM_CAT.equals(id)) return CUSTOM_NAME;
    for (String[] c : CATEGORIES) if (c[0].equals(id)) return c[1];
    return id;
  }

  private static String q(String text) {
    return "„" + text + "“";
  }

  public static int value(int row) {
    return (row + 1) * 100;
  }

  public int price(Tile t) {
    return Market.displayYes(t.qYes, t.qNo, settings.liquidity);
  }

  private boolean tradable(Tile t) {
    return OPEN.equals(t.state) || VOTING.equals(t.state);
  }

  public long wealth(Player p) {
    double w = p.cash;
    for (Map.Entry<String, Position> e : p.pos.entrySet()) {
      Tile t = tile(e.getKey());
      if (t == null || !tradable(t)) continue;
      double py = Market.priceYes(t.qYes, t.qNo, settings.liquidity);
      w += (e.getValue().yes * py + e.getValue().no * (1 - py)) * Market.PAYOUT;
    }
    return Math.round(w);
  }

  public List<Player> ranking() {
    List<Player> r = new ArrayList<>(players);
    final boolean byCash = ENDED.equals(phase) || FINALE_REVEAL.equals(phase);
    Collections.sort(r, new Comparator<Player>() {
      @Override
      public int compare(Player a, Player b) {
        long wa = byCash ? a.cash : wealth(a);
        long wb = byCash ? b.cash : wealth(b);
        if (wa != wb) return Long.compare(wb, wa);
        return a.name.compareToIgnoreCase(b.name);
      }
    });
    return r;
  }

  private static boolean containsName(String text, String name) {
    String lt = text.toLowerCase(Locale.GERMAN);
    String ln = name.toLowerCase(Locale.GERMAN);
    int from = 0;
    for (;;) {
      int i = lt.indexOf(ln, from);
      if (i < 0) return false;
      boolean before = i == 0 || !Character.isLetterOrDigit(lt.charAt(i - 1));
      int end = i + ln.length();
      boolean after = end >= lt.length() || !Character.isLetterOrDigit(lt.charAt(end));
      if (before && after) return true;
      from = i + 1;
    }
  }

  // ---------- Lobby ----------

  /** Neuer Spieler; Rückgabe = Spieler oder null + Fehler in err[0] */
  public Player join(String rawName, long now, String[] err) {
    String name = rawName == null ? "" : rawName.trim().replaceAll("\\s+", " ");
    if (name.length() < 1 || name.length() > 16) {
      err[0] = "Name muss 1–16 Zeichen lang sein";
      return null;
    }
    if (!(LOBBY.equals(phase) || RUNNING.equals(phase))) {
      err[0] = "Das Spiel ist schon im Finale – neue Spieler können nicht mehr einsteigen";
      return null;
    }
    if (players.size() >= MAX_PLAYERS) {
      err[0] = "Die Party ist voll (" + MAX_PLAYERS + " Spieler)";
      return null;
    }
    for (Player o : players) {
      if (o.name.equalsIgnoreCase(name)) {
        err[0] = "Den Namen gibt es schon";
        return null;
      }
    }
    Player p = new Player();
    p.id = nextId("p");
    p.name = name;
    p.token = randomToken();
    p.color = players.size() % 12;
    p.joinedAt = now;
    if (RUNNING.equals(phase)) {
      long sum = 0;
      for (Player o : players) sum += wealth(o);
      p.cash = players.isEmpty() ? settings.startCapital : Math.round((double) sum / players.size());
    } else {
      p.cash = settings.startCapital;
    }
    p.startCash = p.cash;
    players.add(p);
    if (RUNNING.equals(phase)) {
      addNews(now, "info", p.name + " steigt in die Börse ein");
      p.prevRank = players.size();
    }
    emit("join", "name", p.name);
    return p;
  }

  public String submitCustom(Player p, String rawText, int row) {
    if (!LOBBY.equals(phase)) return "Eigene Ereignisse gehen nur vor dem Start";
    String text = rawText == null ? "" : rawText.trim().replaceAll("\\s+", " ");
    if (text.length() < 5 || text.length() > 90) return "Text muss 5–90 Zeichen lang sein";
    if (row < 0 || row >= ROWS) return "Bitte eine Wahrscheinlichkeit wählen";
    int mine = 0;
    for (Custom c : customs) if (c.playerId.equals(p.id) && !"rejected".equals(c.status)) mine++;
    if (mine >= MAX_CUSTOM_PER_PLAYER) return "Höchstens " + MAX_CUSTOM_PER_PLAYER + " eigene Ereignisse";
    Custom c = new Custom();
    c.id = nextId("c");
    c.playerId = p.id;
    c.text = text;
    c.row = row;
    customs.add(c);
    emit("custom", "by", p.name);
    return null;
  }

  public String deleteCustom(Player p, String id) {
    for (Custom c : customs) {
      if (c.id.equals(id) && c.playerId.equals(p.id) && LOBBY.equals(phase)) {
        customs.remove(c);
        return null;
      }
    }
    return "Nicht gefunden";
  }

  public String approveCustom(String id, boolean ok) {
    for (Custom c : customs) {
      if (c.id.equals(id)) {
        c.status = ok ? "approved" : "rejected";
        return null;
      }
    }
    return "Ereignis nicht gefunden";
  }

  public String rename(String playerId, String rawName) {
    Player p = player(playerId);
    if (p == null) return "Spieler nicht gefunden";
    String name = rawName == null ? "" : rawName.trim().replaceAll("\\s+", " ");
    if (name.length() < 1 || name.length() > 16) return "Name muss 1–16 Zeichen lang sein";
    for (Player o : players) if (o != p && o.name.equalsIgnoreCase(name)) return "Den Namen gibt es schon";
    String old = p.name;
    p.name = name;
    // Namen auf dem Brett mitziehen
    for (Tile t : tiles) if (t.subjects.contains(p.id) && !t.custom) t.text = t.text.replace(old, name);
    return null;
  }

  public String kick(String playerId, long now) {
    Player p = player(playerId);
    if (p == null) return "Spieler nicht gefunden";
    players.remove(p);
    customs.removeIf(c -> c.playerId.equals(playerId));
    for (Vote v : votes) {
      v.eligible.remove(playerId);
      v.votes.remove(playerId);
    }
    if (playerId.equals(pickerId)) pickerId = null;
    if (!LOBBY.equals(phase)) addNews(now, "info", p.name + " hat die Börse verlassen");
    return null;
  }

  public String updateSettings(Map<String, Object> m) {
    if (!LOBBY.equals(phase)) return "Einstellungen gehen nur vor dem Start";
    Settings s = settings;
    s.startCapital = clamp(Json.num(m, "startCapital", s.startCapital), 100, 100000);
    s.durationMin = (int) clamp(Json.num(m, "durationMin", s.durationMin), 20, 720);
    s.bellMin = (int) clamp(Json.num(m, "bellMin", s.bellMin), 1, 60);
    s.family = Json.bool(m, "family", s.family);
    s.liquidity = Math.max(3, Math.min(200, Json.dbl(m, "liquidity", s.liquidity)));
    s.closeBeforeMin = (int) clamp(Json.num(m, "closeBeforeMin", s.closeBeforeMin), 2, 30);
    String name = Json.str(m, "partyName", partyName).trim();
    if (!name.isEmpty()) partyName = name.length() > 40 ? name.substring(0, 40) : name;
    for (Player p : players) {
      p.cash = s.startCapital;
      p.startCash = s.startCapital;
    }
    return null;
  }

  private static long clamp(long v, long lo, long hi) {
    return Math.max(lo, Math.min(hi, v));
  }

  // ---------- Start & Brett ----------

  public String start(long now) {
    if (!LOBBY.equals(phase)) return "Das Spiel läuft schon";
    if (players.size() < MIN_PLAYERS) return "Mindestens " + MIN_PLAYERS + " Spieler nötig";
    buildBoard();
    phase = RUNNING;
    startedAt = now;
    endsAt = now + settings.durationMin * 60_000L;
    closeAt = endsAt - settings.closeBeforeMin * 60_000L;
    nextBellAt = now;
    rankSnapAt = now;
    for (Player p : players) {
      p.cash = settings.startCapital;
      p.startCash = settings.startCapital;
    }
    List<Player> r = ranking();
    for (int i = 0; i < r.size(); i++) r.get(i).prevRank = i + 1;
    addNews(now, "glocke", "Die Börse ist eröffnet! Viel Glück, " + partyName + "!");
    emit("start");
    return null;
  }

  void buildBoard() {
    tiles.clear();
    categories.clear();
    List<Custom> approved = new ArrayList<>();
    for (Custom c : customs) if ("approved".equals(c.status)) approved.add(c);
    List<String> cats = new ArrayList<>();
    for (String[] c : CATEGORIES) cats.add(c[0]);
    Collections.shuffle(cats, random);
    List<String> chosen = new ArrayList<>(cats.subList(0, approved.isEmpty() ? COLS : COLS - 1));
    if (!approved.isEmpty()) chosen.add(CUSTOM_CAT);
    categories.addAll(chosen);

    Map<String, Integer> uses = new HashMap<>();
    for (Player p : players) uses.put(p.id, 0);
    Set<String> used = new HashSet<>();
    Tile[][] grid = new Tile[COLS][ROWS];

    for (int c = 0; c < COLS; c++) {
      String cat = chosen.get(c);
      if (CUSTOM_CAT.equals(cat)) continue;
      for (int r = 0; r < ROWS; r++) grid[c][r] = libraryTile(cat, c, r, used, uses);
    }
    int customCol = chosen.indexOf(CUSTOM_CAT);
    List<Custom> extras = new ArrayList<>();
    if (customCol >= 0) {
      approved.sort(Comparator.comparingInt(x -> x.row));
      for (Custom cu : approved) {
        int best = -1;
        for (int d = 0; d < ROWS && best < 0; d++) {
          if (cu.row - d >= 0 && grid[customCol][cu.row - d] == null) best = cu.row - d;
          else if (cu.row + d < ROWS && grid[customCol][cu.row + d] == null) best = cu.row + d;
        }
        if (best < 0) {
          extras.add(cu);
          continue;
        }
        grid[customCol][best] = customTile(cu, customCol, best);
      }
      for (int r = 0; r < ROWS; r++) {
        if (grid[customCol][r] != null) continue;
        // Lücken mit Überraschungen füllen
        Tile t = libraryTile("ueberraschung", customCol, r, used, uses);
        t.category = CUSTOM_CAT;
        grid[customCol][r] = t;
      }
      // Mehr als 5 eigene Ereignisse → ersetzen zufällige Kacheln der gleichen Zeile
      for (Custom cu : extras) {
        List<Integer> cols = new ArrayList<>();
        for (int c = 0; c < COLS; c++) if (c != customCol && !grid[c][cu.row].custom) cols.add(c);
        if (cols.isEmpty()) continue;
        int c = cols.get(random.nextInt(cols.size()));
        Tile t = customTile(cu, c, cu.row);
        t.category = chosen.get(c);
        grid[c][cu.row] = t;
      }
    }
    for (int c = 0; c < COLS; c++) for (int r = 0; r < ROWS; r++) tiles.add(grid[c][r]);
    // Sonderkacheln
    List<Integer> idx = new ArrayList<>();
    for (int i = 0; i < tiles.size(); i++) idx.add(i);
    Collections.shuffle(idx, random);
    tiles.get(idx.get(0)).special = "double";
    tiles.get(idx.get(1)).special = "double";
    tiles.get(idx.get(2)).special = "crash";
  }

  private Tile customTile(Custom cu, int col, int row) {
    Tile t = new Tile();
    t.id = "t" + col + row;
    t.col = col;
    t.row = row;
    t.category = CUSTOM_CAT;
    t.text = cu.text;
    t.custom = true;
    for (Player p : players) if (containsName(cu.text, p.name)) t.subjects.add(p.id);
    return t;
  }

  private Tile libraryTile(String cat, int col, int row, Set<String> used, Map<String, Integer> uses) {
    for (int spread = 0; spread < ROWS; spread++) {
      List<LibEvent> cands = new ArrayList<>();
      for (LibEvent e : library) {
        if (!e.cat.equals(cat) || used.contains(e.text)) continue;
        if (settings.family && !e.family) continue;
        if (Math.abs(e.row - row) != spread) continue;
        cands.add(e);
      }
      Collections.shuffle(cands, random);
      for (LibEvent e : cands) {
        List<String> who = assign(e.placeholders(), uses);
        if (who == null) continue;
        used.add(e.text);
        for (String id : who) uses.put(id, uses.get(id) + 1);
        Tile t = new Tile();
        t.id = "t" + col + row;
        t.col = col;
        t.row = row;
        t.category = cat;
        String text = e.text;
        if (who.size() > 0) text = text.replace("{Spieler}", player(who.get(0)).name);
        if (who.size() > 1) text = text.replace("{Spieler2}", player(who.get(1)).name);
        t.text = text;
        t.subjects.addAll(who);
        return t;
      }
    }
    // Notfall (Bibliothek leer): neutrales Ereignis
    Tile t = new Tile();
    t.id = "t" + col + row;
    t.col = col;
    t.row = row;
    t.category = cat;
    t.text = "Jemand lacht laut los";
    return t;
  }

  /** Wählt n Spieler mit den wenigsten Auftritten (max. 3 je Spieler), oder null */
  private List<String> assign(int n, Map<String, Integer> uses) {
    List<String> out = new ArrayList<>();
    if (n == 0) return out;
    List<String> ids = new ArrayList<>(uses.keySet());
    Collections.shuffle(ids, random);
    ids.sort(Comparator.comparingInt(uses::get));
    for (String id : ids) {
      if (out.size() == n) break;
      if (uses.get(id) < 3) out.add(id);
    }
    return out.size() == n ? out : null;
  }

  // ---------- Takt ----------

  public void tick(long now) {
    if (paused) return;
    if (RUNNING.equals(phase)) {
      if (now >= closeAt) {
        closingBell(now);
        return;
      }
      for (Vote v : new ArrayList<>(votes)) if (!v.needsHost && now >= v.endsAt) finishVote(v, now);
      if (pickerId != null && now >= pickDeadline) autoPick(now);
      if (pickerId == null && now >= nextBellAt && hasHidden()) startPick(now);
      if (now - rankSnapAt >= 120_000) {
        List<Player> r = ranking();
        for (int i = 0; i < r.size(); i++) r.get(i).prevRank = i + 1;
        rankSnapAt = now;
      }
    } else if (FINALE_REVEAL.equals(phase) && finale.auto && now >= finale.nextRevealAt) {
      revealNext(now);
    }
  }

  private boolean hasHidden() {
    for (Tile t : tiles) if (HIDDEN.equals(t.state)) return true;
    return false;
  }

  public String pause(boolean on, long now) {
    if (on == paused) return null;
    if (on) {
      paused = true;
      pausedAt = now;
      addNews(now, "info", "Pause – der Handel ruht");
      emit("pause");
      return null;
    }
    long d = now - pausedAt;
    paused = false;
    endsAt += d;
    closeAt += d;
    nextBellAt += d;
    pickDeadline += d;
    for (Vote v : votes) v.endsAt += d;
    for (Tile t : tiles) if (t.firstBuyUntil > pausedAt) t.firstBuyUntil += d;
    finale.nextRevealAt += d;
    addNews(now, "info", "Weiter geht's – der Handel läuft wieder");
    emit("resume");
    return null;
  }

  /** Gastgeber: Glocke sofort läuten */
  public String bellNow(long now) {
    if (!RUNNING.equals(phase)) return "Das Spiel läuft nicht";
    if (paused) return "Das Spiel ist pausiert";
    if (pickerId != null) return "Es wird schon gewählt";
    if (!hasHidden()) return "Alle Kacheln sind aufgedeckt";
    startPick(now);
    return null;
  }

  private void startPick(long now) {
    List<Player> cands = new ArrayList<>();
    for (Player p : players) if (p.connected) cands.add(p);
    if (cands.isEmpty()) cands.addAll(players);
    if (cands.isEmpty()) return;
    Collections.shuffle(cands, random);
    cands.sort(Comparator.<Player>comparingLong(this::wealth).thenComparingInt(p -> p.picks).thenComparingLong(p -> p.lastPickAt));
    Player p = cands.get(0);
    pickerId = p.id;
    pickDeadline = now + settings.pickSeconds * 1000L;
    addNews(now, "glocke", "Börsenglocke! " + p.name + " wählt die nächste Kachel");
    emit("bell", "picker", p.id, "name", p.name);
  }

  public String pick(Player p, String tileId, long now) {
    if (!RUNNING.equals(phase) || paused) return "Gerade nicht möglich";
    if (!p.id.equals(pickerId)) return "Du bist gerade nicht dran";
    Tile t = tile(tileId);
    if (t == null || !HIDDEN.equals(t.state)) return "Diese Kachel ist schon offen";
    p.picks++;
    p.lastPickAt = now;
    pickerId = null;
    nextBellAt = now + settings.bellMin * 60_000L;
    openTile(t, p.id, now, false);
    return null;
  }

  private void autoPick(long now) {
    Player p = player(pickerId);
    List<Tile> hidden = new ArrayList<>();
    for (Tile t : tiles) if (HIDDEN.equals(t.state)) hidden.add(t);
    pickerId = null;
    nextBellAt = now + settings.bellMin * 60_000L;
    if (hidden.isEmpty()) return;
    Tile t = hidden.get(random.nextInt(hidden.size()));
    if (p != null) {
      p.picks++;
      p.lastPickAt = now;
    }
    openTile(t, p == null ? null : p.id, now, true);
  }

  private void openTile(Tile t, String byId, long now, boolean auto) {
    t.state = OPEN;
    t.openedAt = now;
    t.openedBy = byId;
    t.firstBuyUntil = byId == null ? now : now + settings.firstBuySeconds * 1000L;
    t.qNo = 0;
    t.qYes = Market.qYesForPrice(Market.startPrice(t.row), 0, settings.liquidity);
    t.history.add(new long[] {now, price(t)});
    Player by = player(byId);
    String who = by == null ? "" : (auto ? " (Zufall für " + by.name + ")" : " – gewählt von " + by.name);
    addNews(now, "neu", "Neu an der Börse: " + q(t.text) + " startet bei " + price(t) + who);
    emit("flip", "tile", t.id, "by", by == null ? "" : by.name, "special", t.special);
    if ("double".equals(t.special)) {
      addNews(now, "info", "DOPPEL-DIVIDENDE! " + q(t.text) + " zahlt 200 statt 100 PT pro Aktie");
    } else if ("crash".equals(t.special)) {
      crash(t, now);
    }
  }

  private void crash(Tile source, long now) {
    List<String> cats = new ArrayList<>();
    for (Tile t : tiles) if (t != source && tradable(t) && !cats.contains(t.category)) cats.add(t.category);
    String cat = cats.isEmpty() ? source.category : cats.get(random.nextInt(cats.size()));
    for (Tile t : tiles) {
      if (!t.category.equals(cat) || !tradable(t)) continue;
      double p = Market.priceYes(t.qYes, t.qNo, settings.liquidity);
      double np = Math.max(0.01, p - 0.20);
      t.qYes = Market.qYesForPrice(np, t.qNo, settings.liquidity);
      t.history.add(new long[] {now, price(t)});
    }
    addNews(now, "crash", "BÖRSENCRASH! Alle JA-Kurse in " + q(categoryName(cat)) + " fallen um 20 Punkte");
    emit("crash", "category", categoryName(cat));
  }

  // ---------- Handel ----------

  /** Gemeinsame Prüfung für Kauf/Verkauf. Rückgabe: Fehlertext oder null */
  private String checkTrade(Player p, Tile t, boolean buy, boolean yes, int n, long now) {
    if (!RUNNING.equals(phase)) return "Handel geschlossen";
    if (paused) return "Pause – der Handel ruht";
    if (t == null) return "Ereignis nicht gefunden";
    if (VOTING.equals(t.state)) return "Hier läuft gerade eine Abstimmung – Handel kurz eingefroren";
    if (!OPEN.equals(t.state)) return "Dieses Ereignis wird nicht mehr gehandelt";
    if (n < 1 || n > settings.maxShares) return "Ungültige Anzahl";
    if (buy && t.subjects.contains(p.id)) return "Du kommst in diesem Ereignis vor – kein Insiderhandel";
    if (buy && now < t.firstBuyUntil && !p.id.equals(t.openedBy)) {
      Player by = player(t.openedBy);
      return "Erstkaufrecht: Nur " + (by == null ? "der Wähler" : by.name) + " darf noch " + Math.max(1, (t.firstBuyUntil - now + 999) / 1000) + " Sek. kaufen";
    }
    Position pos = p.pos.get(t.id);
    int have = pos == null ? 0 : (yes ? pos.yes : pos.no);
    if (buy && have + n > settings.maxShares) return "Höchstens " + settings.maxShares + " Aktien pro Seite (du hast " + have + ")";
    if (!buy && have < n) return "Du hast nur " + have + " " + (yes ? "JA" : "NEIN") + "-Aktien";
    return null;
  }

  /** Preis-Vorschau: {ok, amount, priceAfter} oder {error} */
  public Map<String, Object> quote(Player p, String tileId, boolean buy, boolean yes, int n, long now) {
    Tile t = tile(tileId);
    String e = checkTrade(p, t, buy, yes, n, now);
    if (e != null) return Json.m("error", e);
    double b = settings.liquidity;
    long amount = buy ? Market.buyCost(t.qYes, t.qNo, b, yes, n) : Market.sellProceeds(t.qYes, t.qNo, b, yes, n);
    double qy = t.qYes + (yes ? (buy ? n : -n) : 0);
    double qn = t.qNo + (yes ? 0 : (buy ? n : -n));
    return Json.m("amount", amount, "priceAfter", Market.displayYes(qy, qn, b), "afford", !buy || amount <= p.cash);
  }

  public String trade(Player p, String tileId, boolean buy, boolean yes, int n, long now) {
    Tile t = tile(tileId);
    String e = checkTrade(p, t, buy, yes, n, now);
    if (e != null) return e;
    double b = settings.liquidity;
    int before = price(t);
    Position pos = p.pos.get(t.id);
    if (pos == null) {
      pos = new Position();
      p.pos.put(t.id, pos);
    }
    if (buy) {
      long cost = Market.buyCost(t.qYes, t.qNo, b, yes, n);
      if (cost > p.cash) return "Nicht genug Partytaler (" + cost + " PT nötig, du hast " + p.cash + ")";
      p.cash -= cost;
      if (yes) {
        t.qYes += n;
        pos.yes += n;
        pos.costYes += cost;
      } else {
        t.qNo += n;
        pos.no += n;
        pos.costNo += cost;
      }
    } else {
      long got = Market.sellProceeds(t.qYes, t.qNo, b, yes, n);
      p.cash += got;
      if (yes) {
        t.qYes -= n;
        pos.yes -= n;
        pos.procYes += got;
      } else {
        t.qNo -= n;
        pos.no -= n;
        pos.procNo += got;
      }
    }
    int after = price(t);
    if (after != before) {
      t.history.add(new long[] {now, after});
      while (t.history.size() > 300) t.history.remove(1);
    }
    emit("trade", "tile", t.id, "price", after, "delta", after - before, "name", p.name, "buy", buy, "yes", yes, "n", n);
    checkEil(t, now);
    return null;
  }

  private void checkEil(Tile t, long now) {
    if (t.lastEilAt > 0 && now - t.lastEilAt < 120_000) return;
    long ref = t.history.get(0)[1];
    for (long[] h : t.history) {
      if (h[0] <= now - 120_000) ref = h[1];
      else break;
    }
    int cur = price(t);
    long d = cur - ref;
    if (Math.abs(d) < 15) return;
    t.lastEilAt = now;
    String text = "EIL: " + q(t.text) + (d > 0 ? " steigt auf " : " fällt auf ") + cur + "!";
    addNews(now, "eil", text);
    emit("eil", "tile", t.id, "text", text, "up", d > 0);
  }

  // ---------- Melden & Abstimmen ----------

  public String report(Player p, String tileId, long now) {
    if (!RUNNING.equals(phase)) return "Gerade nicht möglich";
    if (paused) return "Pause – erst danach melden";
    Tile t = tile(tileId);
    if (t == null) return "Ereignis nicht gefunden";
    if (VOTING.equals(t.state) || voteOnTile(t.id) != null) return null; // läuft schon – einfach mitmachen
    if (!OPEN.equals(t.state)) return "Dieses Ereignis ist schon entschieden";
    Vote v = new Vote();
    v.id = nextId("v");
    v.tileId = t.id;
    v.reporterId = p.id;
    v.endsAt = now + settings.voteSeconds * 1000L;
    for (Player o : players) if (!o.id.equals(p.id)) v.eligible.add(o.id);
    if (v.eligible.isEmpty()) v.needsHost = true;
    votes.add(v);
    t.state = VOTING;
    addNews(now, "meldung", p.name + " meldet: " + q(t.text) + " ist passiert! Abstimmung läuft");
    emit("vote", "vote", v.id, "tile", t.id, "by", p.name);
    return null;
  }

  public String castVote(Player p, String voteId, boolean yes, long now) {
    Vote v = vote(voteId);
    if (v == null) return "Abstimmung ist schon vorbei";
    if (!v.eligible.contains(p.id)) return "Du hast gemeldet – die anderen stimmen ab";
    if (v.needsHost) return "Gleichstand – jetzt entscheidet der Gastgeber";
    v.votes.put(p.id, yes);
    boolean all = true;
    for (String id : v.eligible) {
      Player o = player(id);
      if (o != null && o.connected && !v.votes.containsKey(id)) all = false;
    }
    if (all) finishVote(v, now);
    return null;
  }

  private void finishVote(Vote v, long now) {
    int yes = 0;
    int cast = 0;
    for (Boolean b : v.votes.values()) {
      cast++;
      if (b) yes++;
    }
    Tile t = tile(v.tileId);
    if (t == null) {
      votes.remove(v);
      return;
    }
    if (cast > 0 && yes * 2 == cast) {
      v.needsHost = true;
      addNews(now, "info", "Gleichstand bei " + q(t.text) + " – der Gastgeber entscheidet");
      emit("tie", "vote", v.id, "tile", t.id);
      return;
    }
    if (yes * 2 > cast && yes >= Math.min(2, Math.max(1, v.eligible.size()))) {
      resolve(t, true, now, true);
    } else {
      failReport(v, t, cast > 0, now);
    }
  }

  private void failReport(Vote v, Tile t, boolean penalize, long now) {
    votes.remove(v);
    t.state = OPEN;
    Player r = player(v.reporterId);
    if (r != null && penalize) {
      long pen = Math.min(r.cash, settings.penalty);
      r.cash -= pen;
      r.falseReports++;
      addNews(now, "abgelehnt", "Abgelehnt: " + q(t.text) + " ist NICHT passiert – " + r.name + " zahlt " + pen + " PT Strafe");
    } else {
      addNews(now, "abgelehnt", "Keine Stimmen zu " + q(t.text) + " – der Handel geht weiter");
    }
    emit("buzzer", "tile", t.id);
  }

  public String hostDecide(String voteId, boolean yes, long now) {
    Vote v = vote(voteId);
    if (v == null) return "Abstimmung nicht gefunden";
    Tile t = tile(v.tileId);
    if (yes) resolve(t, true, now, true);
    else failReport(v, t, true, now);
    return null;
  }

  /** Gastgeber: Ereignis direkt entscheiden (überstimmt jede Abstimmung) */
  public String hostResolve(String tileId, boolean happened, long now) {
    Tile t = tile(tileId);
    if (t == null || !tradable(t)) return "Dieses Ereignis kann nicht mehr entschieden werden";
    resolve(t, happened, now, true);
    return null;
  }

  private void resolve(Tile t, boolean happened, long now, boolean announce) {
    Vote v = voteOnTile(t.id);
    if (v != null) votes.remove(v);
    long payout = "double".equals(t.special) ? 2L * Market.PAYOUT : Market.PAYOUT;
    List<Object[]> winners = new ArrayList<>();
    for (Player p : players) {
      Position pos = p.pos.remove(t.id);
      if (pos == null || (pos.yes == 0 && pos.no == 0 && pos.invested() == 0)) continue;
      int win = happened ? pos.yes : pos.no;
      long amount = win * payout;
      p.cash += amount;
      long profit = amount - pos.invested();
      if (win > 0) p.hits++;
      p.biggestLoss = Math.min(p.biggestLoss, profit);
      p.settled.add(0, Json.m("tile", t.id, "text", t.text, "happened", happened, "amount", amount, "profit", profit));
      while (p.settled.size() > 20) p.settled.remove(p.settled.size() - 1);
      if (amount > 0) winners.add(new Object[] {p.name, amount, p.id});
    }
    t.state = happened ? HAPPENED : NOT_HAPPENED;
    t.resolvedAt = now;
    t.history.add(new long[] {now, happened ? 100 : 0});
    winners.sort((a, b) -> Long.compare((Long) b[1], (Long) a[1]));
    List<Object> w = new ArrayList<>();
    for (Object[] o : winners) w.add(Json.m("name", o[0], "amount", o[1], "id", o[2]));
    if (announce) {
      if (happened) addNews(now, "passiert", "PASSIERT: " + q(t.text) + "! JA-Aktien zahlen " + payout + " PT");
      else addNews(now, "nicht", "Nicht passiert: " + q(t.text) + " – NEIN-Aktien zahlen " + payout + " PT");
      emit("resolve", "tile", t.id, "happened", happened, "winners", w, "text", t.text);
    }
  }

  /** Gastgeber: Ereignis streichen, alle bekommen ihren Einsatz zurück */
  public String cancelTile(String tileId, long now) {
    Tile t = tile(tileId);
    if (t == null || !(tradable(t) || HIDDEN.equals(t.state))) return "Dieses Ereignis kann nicht gestrichen werden";
    Vote v = voteOnTile(t.id);
    if (v != null) votes.remove(v);
    for (Player p : players) {
      Position pos = p.pos.remove(t.id);
      if (pos == null) continue;
      long back = Math.max(0, pos.invested());
      p.cash += back;
      if (back > 0) p.settled.add(0, Json.m("tile", t.id, "text", t.text, "cancelled", true, "amount", back, "profit", 0));
    }
    t.state = CANCELLED;
    t.resolvedAt = now;
    addNews(now, "info", "Gestrichen: " + q(t.text) + " – alle bekommen ihren Einsatz zurück");
    emit("cancel", "tile", t.id);
    return null;
  }

  // ---------- Schlussglocke & Finale ----------

  public String hostCloseTrading(long now) {
    if (!RUNNING.equals(phase)) return "Der Handel läuft nicht";
    if (paused) pause(false, now);
    closingBell(now);
    return null;
  }

  private void closingBell(long now) {
    for (Vote v : new ArrayList<>(votes)) {
      int yes = 0;
      int cast = 0;
      for (Boolean b : v.votes.values()) {
        cast++;
        if (b) yes++;
      }
      Tile t = tile(v.tileId);
      if (t != null && yes * 2 > cast && yes >= Math.min(2, Math.max(1, v.eligible.size()))) resolve(t, true, now, true);
      else votes.remove(v);
    }
    votes.clear();
    pickerId = null;
    int count = 0;
    for (Tile t : tiles) {
      if (tradable(t)) {
        resolve(t, false, now, false);
        count++;
      }
    }
    phase = CLOSED;
    for (Player p : players) p.cashBeforeFinale = p.cash;
    addNews(now, "glocke", "SCHLUSSGLOCKE! Der Handel ist geschlossen" + (count > 0 ? " – " + count + " offene Ereignisse sind nicht passiert, NEIN zahlt aus" : ""));
    emit("closing", "count", count);
  }

  public String hostFinalQuestion(String question, List<Object> answers, long now) {
    if (!(CLOSED.equals(phase) || FINALE_BET.equals(phase))) return "Die Finale Wette kommt nach der Schlussglocke";
    String qText = question == null ? "" : question.trim();
    if (qText.length() < 3 || qText.length() > 120) return "Bitte eine Frage eingeben";
    List<String> a = new ArrayList<>();
    for (Object o : answers) {
      String s = o == null ? "" : o.toString().trim();
      if (!s.isEmpty() && s.length() <= 40) a.add(s);
    }
    if (a.size() < 2 || a.size() > 6) return "2 bis 6 Antworten";
    finale.question = qText;
    finale.answers = a;
    finale.bets.clear();
    finale.correct = -1;
    phase = FINALE_BET;
    addNews(now, "glocke", "FINALE WETTE: " + qText);
    emit("finale");
    return null;
  }

  public String finalBet(Player p, int choice, long amount) {
    if (!FINALE_BET.equals(phase)) return "Gerade kann nicht gewettet werden";
    if (choice < 0 || choice >= finale.answers.size()) return "Bitte eine Antwort wählen";
    if (amount < 0 || amount > p.cash) return "Einsatz muss zwischen 0 und " + p.cash + " PT liegen";
    finale.bets.put(p.id, new long[] {choice, amount});
    emit("bet", "count", finale.bets.size());
    return null;
  }

  public String hostCloseBets(long now) {
    if (!FINALE_BET.equals(phase)) return "Es wird gerade nicht gewettet";
    phase = FINALE_WAIT;
    addNews(now, "info", "Alle Wetten sind gesetzt – jetzt heißt es abwarten");
    emit("betsclosed");
    return null;
  }

  public String hostFinalAnswer(int correct, long now) {
    if (FINALE_BET.equals(phase)) hostCloseBets(now);
    if (!FINALE_WAIT.equals(phase)) return "Erst die Wetten schließen";
    if (correct < 0 || correct >= finale.answers.size()) return "Antwort nicht gefunden";
    finale.correct = correct;
    List<Player> order = new ArrayList<>(players);
    order.sort(Comparator.<Player>comparingLong(p -> p.cash).thenComparing(p -> p.name.toLowerCase(Locale.GERMAN)));
    finale.order.clear();
    for (Player p : order) finale.order.add(p.id);
    finale.revealed = 0;
    finale.nextRevealAt = now + 2500;
    phase = FINALE_REVEAL;
    emit("drum");
    return null;
  }

  public String hostAutoReveal(boolean auto, long now) {
    finale.auto = auto;
    if (auto) finale.nextRevealAt = now + 1500;
    return null;
  }

  public String revealNext(long now) {
    if (!FINALE_REVEAL.equals(phase)) return "Gerade wird nichts aufgedeckt";
    if (finale.revealed >= finale.order.size()) {
      end(now);
      return null;
    }
    Player p = player(finale.order.get(finale.revealed));
    finale.revealed++;
    finale.nextRevealAt = now + 5000;
    if (p != null) {
      long[] bet = finale.bets.get(p.id);
      long amount = bet == null ? 0 : Math.min(bet[1], p.cash);
      boolean right = bet != null && bet[0] == finale.correct;
      p.cash += right ? amount : -amount;
      emit("reveal", "id", p.id, "name", p.name, "choice", bet == null ? -1 : bet[0], "amount", amount, "right", right, "cash", p.cash);
    }
    if (finale.revealed >= finale.order.size()) finale.nextRevealAt = now + 4000;
    return null;
  }

  public String hostSkipFinale(long now) {
    if (!(CLOSED.equals(phase) || FINALE_BET.equals(phase) || FINALE_WAIT.equals(phase))) return "Gerade nicht möglich";
    finale.bets.clear();
    end(now);
    return null;
  }

  private void end(long now) {
    phase = ENDED;
    for (Player p : players) if (p.cashBeforeFinale == null) p.cashBeforeFinale = p.cash;
    results = awards();
    addNews(now, "glocke", "Die Party-Börse ist geschlossen – hier ist der Endstand!");
    emit("ended");
  }

  Map<String, Object> awards() {
    List<Object> list = new ArrayList<>();
    Player shark = null;
    Player crash = null;
    Player prophet = null;
    Player rumor = null;
    for (Player p : players) {
      long profit = p.cashBeforeFinale - p.startCash;
      if (profit > 0 && (shark == null || profit > shark.cashBeforeFinale - shark.startCash)) shark = p;
      if (p.biggestLoss < 0 && (crash == null || p.biggestLoss < crash.biggestLoss)) crash = p;
      if (p.hits > 0 && (prophet == null || p.hits > prophet.hits)) prophet = p;
      if (p.falseReports > 0 && (rumor == null || p.falseReports > rumor.falseReports)) rumor = p;
    }
    if (shark != null) list.add(Json.m("key", "hai", "title", "Börsenhai", "name", shark.name, "detail", "+" + (shark.cashBeforeFinale - shark.startCash) + " PT Gewinn an der Börse"));
    if (crash != null) list.add(Json.m("key", "crash", "title", "Größter Crash", "name", crash.name, "detail", crash.biggestLoss + " PT mit einer einzigen Aktie"));
    if (prophet != null) list.add(Json.m("key", "prophet", "title", "Prophet", "name", prophet.name, "detail", prophet.hits + " richtige Treffer"));
    if (rumor != null) list.add(Json.m("key", "geruechte", "title", "Gerüchteküche", "name", rumor.name, "detail", rumor.falseReports + "× falsch gemeldet"));
    List<Object> rank = new ArrayList<>();
    List<Player> r = ranking();
    for (int i = 0; i < r.size(); i++) {
      Player p = r.get(i);
      rank.add(Json.m("rank", i + 1, "id", p.id, "name", p.name, "cash", p.cash, "color", p.color));
    }
    return Json.m("awards", list, "ranking", rank);
  }

  /** Gastgeber: komplett neue Party (gleiche Spieler bleiben, alles andere zurück auf Anfang) */
  public void reset(long now) {
    List<Player> keep = new ArrayList<>(players);
    phase = LOBBY;
    tiles.clear();
    categories.clear();
    votes.clear();
    customs.clear();
    news.clear();
    finale = new Finale();
    results = null;
    pickerId = null;
    paused = false;
    code = randomCode(4);
    players.clear();
    for (Player o : keep) {
      Player p = new Player();
      p.id = o.id;
      p.name = o.name;
      p.token = o.token;
      p.color = o.color;
      p.connected = o.connected;
      p.joinedAt = now;
      p.cash = settings.startCapital;
      p.startCash = settings.startCapital;
      players.add(p);
    }
    emit("reset");
  }

  // ---------- Ansichten ----------

  private Map<String, Object> tileView(Tile t, long now) {
    Map<String, Object> m = Json.m("id", t.id, "col", t.col, "row", t.row, "value", value(t.row), "state", t.state, "category", t.category);
    if (HIDDEN.equals(t.state)) return m;
    m.put("text", t.text);
    m.put("price", tradable(t) ? price(t) : (HAPPENED.equals(t.state) ? 100 : 0));
    m.put("special", t.special);
    m.put("subjects", t.subjects);
    m.put("openedAt", t.openedAt);
    m.put("firstBuyUntil", t.firstBuyUntil);
    Player by = player(t.openedBy);
    m.put("openedBy", by == null ? "" : by.name);
    m.put("openedById", t.openedBy == null ? "" : t.openedBy);
    // Kurve: höchstens 40 Punkte
    List<Object> h = new ArrayList<>();
    int n = t.history.size();
    int step = Math.max(1, (int) Math.ceil(n / 40.0));
    for (int i = 0; i < n; i += step) h.add(t.history.get(i)[1]);
    if (n > 0 && (n - 1) % step != 0) h.add(t.history.get(n - 1)[1]);
    m.put("history", h);
    long ref = n > 0 ? t.history.get(0)[1] : price(t);
    for (long[] e : t.history) {
      if (e[0] <= now - 120_000) ref = e[1];
      else break;
    }
    m.put("delta", (tradable(t) ? price(t) : 0) - ref);
    return m;
  }

  public Map<String, Object> publicView(long now) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("phase", phase);
    m.put("party", partyName);
    m.put("code", code);
    m.put("now", now);
    m.put("startedAt", startedAt);
    m.put("endsAt", endsAt);
    m.put("closeAt", closeAt);
    m.put("nextBellAt", nextBellAt);
    m.put("paused", paused);
    m.put("pausedAt", pausedAt);
    m.put("settings", Json.m("startCapital", settings.startCapital, "durationMin", settings.durationMin, "bellMin", settings.bellMin,
        "family", settings.family, "liquidity", settings.liquidity, "maxShares", settings.maxShares, "voteSeconds", settings.voteSeconds,
        "firstBuySeconds", settings.firstBuySeconds, "pickSeconds", settings.pickSeconds, "penalty", settings.penalty, "closeBeforeMin", settings.closeBeforeMin));
    List<Object> cats = new ArrayList<>();
    for (String c : categories) cats.add(Json.m("id", c, "name", categoryName(c)));
    m.put("categories", cats);
    List<Object> tl = new ArrayList<>();
    for (Tile t : tiles) tl.add(tileView(t, now));
    m.put("tiles", tl);
    List<Object> pl = new ArrayList<>();
    List<Player> r = ranking();
    for (int i = 0; i < r.size(); i++) {
      Player p = r.get(i);
      pl.add(Json.m("id", p.id, "name", p.name, "wealth", wealth(p), "cash", p.cash, "rank", i + 1, "move", p.prevRank == 0 ? 0 : p.prevRank - (i + 1), "connected", p.connected, "color", p.color));
    }
    m.put("players", pl);
    Player picker = player(pickerId);
    m.put("picker", picker == null ? null : Json.m("id", picker.id, "name", picker.name, "deadline", pickDeadline));
    List<Object> vl = new ArrayList<>();
    for (Vote v : votes) {
      Player rep = player(v.reporterId);
      Tile t = tile(v.tileId);
      vl.add(Json.m("id", v.id, "tile", v.tileId, "text", t == null ? "" : t.text, "reporter", rep == null ? "" : rep.name, "reporterId", v.reporterId,
          "endsAt", v.endsAt, "cast", v.votes.size(), "eligible", v.eligible.size(), "needsHost", v.needsHost));
    }
    m.put("votes", vl);
    List<Object> nl = new ArrayList<>();
    for (int i = news.size() - 1; i >= 0 && nl.size() < 15; i--) {
      News n = news.get(i);
      nl.add(Json.m("id", n.id, "t", n.t, "kind", n.kind, "text", n.text));
    }
    m.put("news", nl);
    Map<String, Object> fin = Json.m("question", finale.question, "answers", finale.answers, "betCount", finale.bets.size(), "auto", finale.auto);
    if (FINALE_REVEAL.equals(phase) || ENDED.equals(phase)) {
      fin.put("correct", finale.correct);
      List<Object> rev = new ArrayList<>();
      for (int i = 0; i < finale.revealed && i < finale.order.size(); i++) {
        Player p = player(finale.order.get(i));
        if (p == null) continue;
        long[] bet = finale.bets.get(p.id);
        rev.add(Json.m("id", p.id, "name", p.name, "choice", bet == null ? -1 : bet[0], "amount", bet == null ? 0 : bet[1],
            "right", bet != null && bet[0] == finale.correct, "cash", p.cash, "color", p.color));
      }
      fin.put("revealed", rev);
      fin.put("total", finale.order.size());
    }
    m.put("finale", fin);
    if (results != null) m.put("results", results);
    return m;
  }

  public Map<String, Object> playerView(Player p, long now) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", p.id);
    m.put("name", p.name);
    m.put("cash", p.cash);
    m.put("wealth", wealth(p));
    m.put("startCash", p.startCash);
    List<Object> pos = new ArrayList<>();
    for (Map.Entry<String, Position> e : p.pos.entrySet()) {
      Tile t = tile(e.getKey());
      Position ps = e.getValue();
      if (t == null || (ps.yes == 0 && ps.no == 0)) continue;
      double py = Market.priceYes(t.qYes, t.qNo, settings.liquidity);
      long value = Math.round((ps.yes * py + ps.no * (1 - py)) * Market.PAYOUT);
      pos.add(Json.m("tile", t.id, "yes", ps.yes, "no", ps.no, "value", value, "invested", ps.invested(), "pnl", value - ps.invested()));
    }
    m.put("positions", pos);
    List<String> subjectOf = new ArrayList<>();
    for (Tile t : tiles) if (t.subjects.contains(p.id)) subjectOf.add(t.id);
    m.put("subjectOf", subjectOf);
    Map<String, Object> myVotes = new LinkedHashMap<>();
    for (Vote v : votes) if (v.votes.containsKey(p.id)) myVotes.put(v.id, v.votes.get(p.id));
    m.put("myVotes", myVotes);
    List<Object> cl = new ArrayList<>();
    for (Custom c : customs) if (c.playerId.equals(p.id)) cl.add(Json.m("id", c.id, "text", c.text, "row", c.row, "status", c.status));
    m.put("customs", cl);
    long[] bet = finale.bets.get(p.id);
    m.put("finalBet", bet == null ? null : Json.m("choice", bet[0], "amount", bet[1]));
    m.put("settled", p.settled);
    m.put("hits", p.hits);
    return m;
  }

  public Map<String, Object> hostView(long now) {
    Map<String, Object> m = new LinkedHashMap<>();
    List<Object> cl = new ArrayList<>();
    for (Custom c : customs) {
      Player p = player(c.playerId);
      cl.add(Json.m("id", c.id, "text", c.text, "row", c.row, "status", c.status, "by", p == null ? "?" : p.name));
    }
    m.put("customs", cl);
    List<Object> bets = new ArrayList<>();
    for (Player p : players) bets.add(Json.m("name", p.name, "placed", finale.bets.containsKey(p.id)));
    m.put("bets", bets);
    List<Object> specials = new ArrayList<>();
    for (Tile t : tiles) if (!t.special.isEmpty()) specials.add(Json.m("tile", t.id, "special", t.special));
    m.put("specials", specials);
    return m;
  }

  // ---------- Speichern & Laden ----------

  public Map<String, Object> toJson() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("version", 1);
    m.put("settings", Json.m("startCapital", settings.startCapital, "durationMin", settings.durationMin, "bellMin", settings.bellMin,
        "family", settings.family, "liquidity", settings.liquidity, "maxShares", settings.maxShares, "pickSeconds", settings.pickSeconds,
        "firstBuySeconds", settings.firstBuySeconds, "voteSeconds", settings.voteSeconds, "penalty", settings.penalty, "closeBeforeMin", settings.closeBeforeMin));
    m.put("phase", phase);
    m.put("partyName", partyName);
    m.put("code", code);
    m.put("startedAt", startedAt);
    m.put("endsAt", endsAt);
    m.put("closeAt", closeAt);
    m.put("nextBellAt", nextBellAt);
    m.put("paused", paused);
    m.put("pausedAt", pausedAt);
    m.put("pickerId", pickerId);
    m.put("pickDeadline", pickDeadline);
    m.put("categories", new ArrayList<Object>(categories));
    m.put("rankSnapAt", rankSnapAt);
    m.put("seq", seq);
    List<Object> pl = new ArrayList<>();
    for (Player p : players) {
      Map<String, Object> pm = Json.m("id", p.id, "name", p.name, "token", p.token, "cash", p.cash, "startCash", p.startCash, "color", p.color,
          "joinedAt", p.joinedAt, "hits", p.hits, "falseReports", p.falseReports, "picks", p.picks, "lastPickAt", p.lastPickAt,
          "biggestLoss", p.biggestLoss, "prevRank", p.prevRank, "settled", p.settled, "cashBeforeFinale", p.cashBeforeFinale);
      Map<String, Object> pos = new LinkedHashMap<>();
      for (Map.Entry<String, Position> e : p.pos.entrySet()) {
        Position x = e.getValue();
        pos.put(e.getKey(), Json.m("yes", x.yes, "no", x.no, "costYes", x.costYes, "costNo", x.costNo, "procYes", x.procYes, "procNo", x.procNo));
      }
      pm.put("pos", pos);
      pl.add(pm);
    }
    m.put("players", pl);
    List<Object> tl = new ArrayList<>();
    for (Tile t : tiles) {
      List<Object> h = new ArrayList<>();
      for (long[] e : t.history) h.add(e);
      tl.add(Json.m("id", t.id, "col", t.col, "row", t.row, "category", t.category, "text", t.text, "subjects", new ArrayList<Object>(t.subjects),
          "special", t.special, "state", t.state, "openedAt", t.openedAt, "openedBy", t.openedBy, "firstBuyUntil", t.firstBuyUntil,
          "qYes", t.qYes, "qNo", t.qNo, "history", h, "resolvedAt", t.resolvedAt, "lastEilAt", t.lastEilAt, "custom", t.custom));
    }
    m.put("tiles", tl);
    List<Object> vl = new ArrayList<>();
    for (Vote v : votes) {
      vl.add(Json.m("id", v.id, "tileId", v.tileId, "reporterId", v.reporterId, "endsAt", v.endsAt, "votes", new LinkedHashMap<String, Object>(v.votes),
          "eligible", new ArrayList<Object>(v.eligible), "needsHost", v.needsHost));
    }
    m.put("votes", vl);
    List<Object> cl = new ArrayList<>();
    for (Custom c : customs) cl.add(Json.m("id", c.id, "playerId", c.playerId, "text", c.text, "row", c.row, "status", c.status));
    m.put("customs", cl);
    List<Object> nl = new ArrayList<>();
    for (News n : news) nl.add(Json.m("id", n.id, "t", n.t, "kind", n.kind, "text", n.text));
    m.put("news", nl);
    Map<String, Object> bets = new LinkedHashMap<>();
    for (Map.Entry<String, long[]> e : finale.bets.entrySet()) bets.put(e.getKey(), e.getValue());
    m.put("finale", Json.m("question", finale.question, "answers", new ArrayList<Object>(finale.answers), "bets", bets, "correct", finale.correct,
        "order", new ArrayList<Object>(finale.order), "revealed", finale.revealed, "nextRevealAt", finale.nextRevealAt, "auto", finale.auto));
    m.put("results", results);
    return m;
  }

  @SuppressWarnings("unchecked")
  public static Game fromJson(Map<String, Object> m, List<LibEvent> library, Random random) {
    Game g = new Game(library, random);
    Map<String, Object> s = Json.map(m, "settings");
    g.settings.startCapital = Json.num(s, "startCapital", 1000);
    g.settings.durationMin = (int) Json.num(s, "durationMin", 180);
    g.settings.bellMin = (int) Json.num(s, "bellMin", 10);
    g.settings.family = Json.bool(s, "family", false);
    g.settings.liquidity = Json.dbl(s, "liquidity", 20);
    g.settings.maxShares = (int) Json.num(s, "maxShares", 25);
    g.settings.pickSeconds = (int) Json.num(s, "pickSeconds", 45);
    g.settings.firstBuySeconds = (int) Json.num(s, "firstBuySeconds", 15);
    g.settings.voteSeconds = (int) Json.num(s, "voteSeconds", 30);
    g.settings.penalty = (int) Json.num(s, "penalty", 20);
    g.settings.closeBeforeMin = (int) Json.num(s, "closeBeforeMin", 10);
    g.phase = Json.str(m, "phase", LOBBY);
    g.partyName = Json.str(m, "partyName", "Partybörse");
    g.code = Json.str(m, "code", g.code);
    g.startedAt = Json.num(m, "startedAt", 0);
    g.endsAt = Json.num(m, "endsAt", 0);
    g.closeAt = Json.num(m, "closeAt", 0);
    g.nextBellAt = Json.num(m, "nextBellAt", 0);
    g.paused = Json.bool(m, "paused", false);
    g.pausedAt = Json.num(m, "pausedAt", 0);
    g.pickerId = Json.str(m, "pickerId", null);
    g.pickDeadline = Json.num(m, "pickDeadline", 0);
    for (Object o : Json.list(m, "categories")) g.categories.add((String) o);
    g.rankSnapAt = Json.num(m, "rankSnapAt", 0);
    g.seq = Json.num(m, "seq", 1);
    for (Object o : Json.list(m, "players")) {
      Map<String, Object> pm = (Map<String, Object>) o;
      Player p = new Player();
      p.id = Json.str(pm, "id", "");
      p.name = Json.str(pm, "name", "?");
      p.token = Json.str(pm, "token", "");
      p.cash = Json.num(pm, "cash", 0);
      p.startCash = Json.num(pm, "startCash", 0);
      p.color = (int) Json.num(pm, "color", 0);
      p.joinedAt = Json.num(pm, "joinedAt", 0);
      p.hits = (int) Json.num(pm, "hits", 0);
      p.falseReports = (int) Json.num(pm, "falseReports", 0);
      p.picks = (int) Json.num(pm, "picks", 0);
      p.lastPickAt = Json.num(pm, "lastPickAt", 0);
      p.biggestLoss = Json.num(pm, "biggestLoss", 0);
      p.prevRank = (int) Json.num(pm, "prevRank", 0);
      for (Object so : Json.list(pm, "settled")) p.settled.add((Map<String, Object>) so);
      Object cbf = pm.get("cashBeforeFinale");
      p.cashBeforeFinale = cbf instanceof Number ? ((Number) cbf).longValue() : null;
      for (Map.Entry<String, Object> e : Json.map(pm, "pos").entrySet()) {
        Map<String, Object> x = (Map<String, Object>) e.getValue();
        Position ps = new Position();
        ps.yes = (int) Json.num(x, "yes", 0);
        ps.no = (int) Json.num(x, "no", 0);
        ps.costYes = Json.num(x, "costYes", 0);
        ps.costNo = Json.num(x, "costNo", 0);
        ps.procYes = Json.num(x, "procYes", 0);
        ps.procNo = Json.num(x, "procNo", 0);
        p.pos.put(e.getKey(), ps);
      }
      g.players.add(p);
    }
    for (Object o : Json.list(m, "tiles")) {
      Map<String, Object> tm = (Map<String, Object>) o;
      Tile t = new Tile();
      t.id = Json.str(tm, "id", "");
      t.col = (int) Json.num(tm, "col", 0);
      t.row = (int) Json.num(tm, "row", 0);
      t.category = Json.str(tm, "category", "");
      t.text = Json.str(tm, "text", "");
      for (Object so : Json.list(tm, "subjects")) t.subjects.add((String) so);
      t.special = Json.str(tm, "special", "");
      t.state = Json.str(tm, "state", HIDDEN);
      t.openedAt = Json.num(tm, "openedAt", 0);
      t.openedBy = Json.str(tm, "openedBy", null);
      t.firstBuyUntil = Json.num(tm, "firstBuyUntil", 0);
      t.qYes = Json.dbl(tm, "qYes", 0);
      t.qNo = Json.dbl(tm, "qNo", 0);
      for (Object ho : Json.list(tm, "history")) {
        List<Object> h = (List<Object>) ho;
        t.history.add(new long[] {((Number) h.get(0)).longValue(), ((Number) h.get(1)).longValue()});
      }
      t.resolvedAt = Json.num(tm, "resolvedAt", 0);
      t.lastEilAt = Json.num(tm, "lastEilAt", 0);
      t.custom = Json.bool(tm, "custom", false);
      g.tiles.add(t);
    }
    for (Object o : Json.list(m, "votes")) {
      Map<String, Object> vm = (Map<String, Object>) o;
      Vote v = new Vote();
      v.id = Json.str(vm, "id", "");
      v.tileId = Json.str(vm, "tileId", "");
      v.reporterId = Json.str(vm, "reporterId", "");
      v.endsAt = Json.num(vm, "endsAt", 0);
      for (Map.Entry<String, Object> e : Json.map(vm, "votes").entrySet()) v.votes.put(e.getKey(), (Boolean) e.getValue());
      for (Object eo : Json.list(vm, "eligible")) v.eligible.add((String) eo);
      v.needsHost = Json.bool(vm, "needsHost", false);
      g.votes.add(v);
    }
    for (Object o : Json.list(m, "customs")) {
      Map<String, Object> cm = (Map<String, Object>) o;
      Custom c = new Custom();
      c.id = Json.str(cm, "id", "");
      c.playerId = Json.str(cm, "playerId", "");
      c.text = Json.str(cm, "text", "");
      c.row = (int) Json.num(cm, "row", 0);
      c.status = Json.str(cm, "status", "pending");
      g.customs.add(c);
    }
    for (Object o : Json.list(m, "news")) {
      Map<String, Object> nm = (Map<String, Object>) o;
      News n = new News();
      n.id = Json.num(nm, "id", 0);
      n.t = Json.num(nm, "t", 0);
      n.kind = Json.str(nm, "kind", "info");
      n.text = Json.str(nm, "text", "");
      g.news.add(n);
    }
    Map<String, Object> f = Json.map(m, "finale");
    g.finale.question = Json.str(f, "question", "");
    for (Object a : Json.list(f, "answers")) g.finale.answers.add((String) a);
    for (Map.Entry<String, Object> e : Json.map(f, "bets").entrySet()) {
      List<Object> b = (List<Object>) e.getValue();
      g.finale.bets.put(e.getKey(), new long[] {((Number) b.get(0)).longValue(), ((Number) b.get(1)).longValue()});
    }
    g.finale.correct = (int) Json.num(f, "correct", -1);
    for (Object a : Json.list(f, "order")) g.finale.order.add((String) a);
    g.finale.revealed = (int) Json.num(f, "revealed", 0);
    g.finale.nextRevealAt = Json.num(f, "nextRevealAt", 0);
    g.finale.auto = Json.bool(f, "auto", true);
    Object r = m.get("results");
    g.results = r instanceof Map ? (Map<String, Object>) r : null;
    return g;
  }
}
