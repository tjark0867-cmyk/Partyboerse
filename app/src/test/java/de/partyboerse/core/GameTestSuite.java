package de.partyboerse.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Tests ohne Test-Framework (laufen mit „java“ direkt und in Gradle über GameTest).
 * Rückgabe von run(): Anzahl Fehler.
 */
public final class GameTestSuite {
  private static int failures;
  private static int passed;

  public static void main(String[] args) throws Exception {
    int f = run(args.length > 0 ? args[0] : "app/src/main/assets/web/events.json");
    System.out.println(f == 0 ? "ALLE TESTS OK (" + passed + ")" : f + " FEHLER");
    System.exit(f == 0 ? 0 : 1);
  }

  static void ok(boolean cond, String msg) {
    if (cond) {
      passed++;
    } else {
      failures++;
      System.out.println("✗ " + msg);
    }
  }

  static void eq(long a, long b, String msg) {
    ok(a == b, msg + " (erwartet " + b + ", war " + a + ")");
  }

  public static int run(String eventsPath) throws Exception {
    failures = 0;
    passed = 0;
    List<Game.LibEvent> lib = Library.parse(new String(Files.readAllBytes(Paths.get(eventsPath)), StandardCharsets.UTF_8));
    market();
    library(lib);
    flow(lib);
    votes(lib);
    insiderAndLimits(lib);
    specials(lib);
    cancelAndKick(lib);
    closingAndFinale(lib);
    persistence(lib);
    pauseAndLateJoin(lib);
    customs(lib);
    json();
    return failures;
  }

  // ---------- Markt ----------

  static void market() {
    double b = 20;
    for (int row = 0; row < 5; row++) {
      double qy = Market.qYesForPrice(Market.startPrice(row), 0, b);
      eq(Market.displayYes(qy, 0, b), new int[] {70, 50, 35, 20, 10}[row], "Startkurs Zeile " + row);
    }
    // 10 JA bei 50 → ~62
    eq(Market.displayYes(10, 0, b), 62, "10 JA-Aktien bewegen 50 → 62");
    long cost = Market.buyCost(0, 0, b, true, 10);
    ok(cost > 500 && cost < 620, "10 JA bei Kurs 50 kosten zwischen 500 und 620 PT (" + cost + ")");
    long back = Market.sellProceeds(10, 0, b, true, 10);
    ok(back <= cost && cost - back <= 1, "Kaufen + sofort Verkaufen verliert höchstens 1 PT Rundung (" + cost + "/" + back + ")");
    // JA + NEIN zusammen kosten etwa 100 pro Paar
    long y = Market.buyCost(0, 0, b, true, 1);
    long n = Market.buyCost(1, 0, b, false, 1);
    ok(Math.abs(y + n - 100) <= 2, "1 JA + 1 NEIN ≈ 100 PT (" + (y + n) + ")");
    // Grenzen
    ok(Market.displayYes(500, 0, b) == 99, "Kurs geht nie über 99");
    ok(Market.displayYes(0, 500, b) == 1, "Kurs geht nie unter 1");
    long nearSure = Market.buyCost(200, 0, b, true, 1);
    ok(nearSure >= 99 && nearSure <= 100, "Fast sichere Aktie kostet fast 100 (" + nearSure + ")");
  }

  static void library(List<Game.LibEvent> lib) {
    ok(lib.size() >= 150, "mindestens 150 Ereignisse (" + lib.size() + ")");
    for (String[] c : Game.CATEGORIES) {
      int count = 0;
      for (int r = 0; r < 5; r++) {
        int all = 0;
        int fam = 0;
        int noPh = 0;
        for (Game.LibEvent e : lib) {
          if (!e.cat.equals(c[0]) || e.row != r) continue;
          all++;
          count++;
          if (e.family) fam++;
          if (e.placeholders() == 0) noPh++;
        }
        ok(all >= 3, c[0] + " Zeile " + r + " hat genug Ereignisse");
        ok(fam >= 1, c[0] + " Zeile " + r + " hat ein familientaugliches Ereignis");
        ok(noPh >= 2, c[0] + " Zeile " + r + " hat Ereignisse ohne Namen");
      }
      ok(count >= 20, c[0] + " hat mindestens 20 Ereignisse");
    }
  }

  // ---------- Hilfen ----------

  static Game newGame(List<Game.LibEvent> lib, int players, long seed) {
    Game g = new Game(lib, new Random(seed));
    String[] err = new String[1];
    String[] names = {"Tom", "Lisa", "Ben", "Mia", "Jonas", "Lea"};
    for (int i = 0; i < players; i++) {
      Game.Player p = g.join(names[i], 1000, err);
      p.connected = true;
    }
    return g;
  }

  static Game started(List<Game.LibEvent> lib, int players, long seed) {
    Game g = newGame(lib, players, seed);
    ok(g.start(10_000) == null, "Start klappt");
    return g;
  }

  /** Lässt den Wähler eine bestimmte Kachel ohne Sonderfunktion öffnen */
  static Game.Tile openPlain(Game g, long now, int row) {
    if (g.pickerId == null) g.bellNow(now);
    Game.Player picker = g.player(g.pickerId);
    Game.Tile pick = null;
    for (Game.Tile t : g.tiles) if (Game.HIDDEN.equals(t.state) && t.special.isEmpty() && t.row == row && t.subjects.isEmpty()) pick = t;
    if (pick == null) for (Game.Tile t : g.tiles) if (Game.HIDDEN.equals(t.state) && t.special.isEmpty() && t.subjects.isEmpty()) pick = t;
    ok(g.pick(picker, pick.id, now) == null, "Kachel wählen");
    return pick;
  }

  // ---------- Ablauf ----------

  static void flow(List<Game.LibEvent> lib) {
    Game g = newGame(lib, 2, 1);
    ok(g.start(5000) != null, "Start mit 2 Spielern geht nicht");
    String[] err = new String[1];
    ok(g.join("tom", 2000, err) == null && err[0].contains("gibt es schon"), "Doppelter Name wird abgelehnt");
    g.join("Ben", 2000, err).connected = true;
    ok(g.start(10_000) == null, "Start mit 3 Spielern");
    eq(g.tiles.size(), 25, "25 Kacheln");
    eq(g.categories.size(), 5, "5 Kategorien");
    int doubles = 0;
    int crashes = 0;
    for (Game.Tile t : g.tiles) {
      if ("double".equals(t.special)) doubles++;
      if ("crash".equals(t.special)) crashes++;
      ok(t.text != null && !t.text.contains("{Spieler"), "Platzhalter ersetzt: " + t.text);
    }
    eq(doubles, 2, "2 Doppel-Dividenden");
    eq(crashes, 1, "1 Börsencrash");
    for (Game.Player p : g.players) {
      int uses = 0;
      for (Game.Tile t : g.tiles) if (t.subjects.contains(p.id)) uses++;
      ok(uses <= 3, p.name + " höchstens 3× auf dem Brett");
    }
    // Erste Glocke sofort
    g.tick(10_000);
    ok(g.pickerId != null, "Erste Glocke läutet beim Start");
    Game.Player picker = g.player(g.pickerId);
    Game.Tile t = null;
    for (Game.Tile x : g.tiles) if (x.special.isEmpty() && x.subjects.isEmpty() && x.row == 1) t = x;
    ok(g.pick(picker, t.id, 11_000) == null, "Wähler deckt Kachel auf");
    eq(g.price(t), 50, "Zeile 200 startet bei 50");
    ok(g.nextBellAt == 11_000 + 10 * 60_000L, "Nächste Glocke in 10 Minuten");
    Game.Player other = null;
    for (Game.Player p : g.players) if (p != picker) other = p;
    // Erstkaufrecht
    ok(g.trade(other, t.id, true, true, 1, 12_000) != null, "Andere dürfen in den ersten 15 Sek. nicht kaufen");
    ok(g.trade(picker, t.id, true, true, 5, 12_000) == null, "Wähler darf sofort kaufen");
    ok(g.trade(other, t.id, true, false, 5, 27_000) == null, "Nach 15 Sek. dürfen alle kaufen");
    // Verkauf
    long cashBefore = other.cash;
    ok(g.trade(other, t.id, false, false, 2, 28_000) == null, "Verkaufen klappt");
    ok(other.cash > cashBefore, "Verkauf bringt Geld");
    ok(g.trade(other, t.id, false, false, 9, 28_000) != null, "Mehr verkaufen als man hat geht nicht");
    // Nicht genug Geld
    Game.Player rich = other;
    rich.cash = 10;
    ok(g.trade(rich, t.id, true, true, 5, 29_000).contains("Nicht genug"), "Zu wenig Geld wird abgelehnt");
    rich.cash = 1000;
    // Auto-Pick nach Ablauf
    g.bellNow(30_000);
    ok(g.pickerId != null, "Gastgeber läutet die Glocke");
    g.tick(30_000 + 46_000);
    ok(g.pickerId == null, "Nach 45 Sek. wird automatisch gewählt");
    int open = 0;
    for (Game.Tile x : g.tiles) if (!Game.HIDDEN.equals(x.state)) open++;
    eq(open, 2, "2 Kacheln offen");
    // Ärmster wählt
    g.bellNow(100_000);
    long minW = Long.MAX_VALUE;
    for (Game.Player p : g.players) minW = Math.min(minW, g.wealth(p));
    eq(g.wealth(g.player(g.pickerId)), minW, "Spieler mit kleinstem Vermögen wählt");
  }

  // ---------- Abstimmen ----------

  static void votes(List<Game.LibEvent> lib) {
    Game g = started(lib, 4, 2);
    Game.Tile t = openPlain(g, 11_000, 0);
    long now = 40_000;
    Game.Player a = g.players.get(0);
    Game.Player b = g.players.get(1);
    Game.Player c = g.players.get(2);
    Game.Player d = g.players.get(3);
    ok(g.trade(a, t.id, true, true, 10, now) == null, "A kauft 10 JA");
    ok(g.trade(b, t.id, true, false, 4, now) == null, "B kauft 4 NEIN");
    long aCash = a.cash;
    long bCash = b.cash;
    ok(g.report(c, t.id, now) == null, "C meldet");
    eq(g.votes.size(), 1, "eine Abstimmung");
    ok(g.report(d, t.id, now) == null && g.votes.size() == 1, "Doppelte Meldung → nur eine Abstimmung");
    ok(g.trade(a, t.id, true, true, 1, now).contains("Abstimmung"), "Während der Abstimmung kein Handel");
    Game.Vote v = g.votes.get(0);
    ok(g.castVote(c, v.id, true, now) != null, "Melder stimmt nicht mit ab");
    g.castVote(a, v.id, true, now);
    g.castVote(b, v.id, true, now);
    g.castVote(d, v.id, true, now);
    eq(g.votes.size(), 0, "Alle haben abgestimmt → sofort entschieden");
    ok(Game.HAPPENED.equals(t.state), "Ereignis ist passiert");
    eq(a.cash - aCash, 1000, "10 JA-Aktien zahlen 1000 PT");
    eq(b.cash - bCash, 0, "NEIN geht leer aus");
    eq(a.hits, 1, "A hat einen Treffer");
    ok(b.biggestLoss < 0, "B hat Verlust gemacht");

    // Falsche Meldung: Strafe
    Game.Tile t2 = openPlain(g, 50_000, 2);
    long cCash = c.cash;
    g.report(c, t2.id, 60_000);
    Game.Vote v2 = g.votes.get(0);
    g.castVote(a, v2.id, false, 61_000);
    g.castVote(b, v2.id, true, 61_000);
    g.castVote(d, v2.id, false, 61_000);
    ok(Game.OPEN.equals(t2.state), "Abgelehnt → wieder offen");
    eq(cCash - c.cash, 20, "Falsche Meldung kostet 20 PT");
    eq(c.falseReports, 1, "Falsche Meldung wird gezählt");

    // Gleichstand → Gastgeber
    g.report(c, t2.id, 70_000);
    Game.Vote v3 = g.votes.get(0);
    g.castVote(a, v3.id, true, 71_000);
    g.castVote(b, v3.id, false, 71_000);
    g.tick(70_000 + 31_000);
    ok(v3.needsHost, "Gleichstand → Gastgeber entscheidet");
    g.tick(70_000 + 120_000);
    ok(g.votes.contains(v3), "Gleichstand wartet auf den Gastgeber");
    ok(g.hostDecide(v3.id, true, 200_000) == null && Game.HAPPENED.equals(t2.state), "Gastgeber entscheidet: passiert");

    // Zeitablauf mit nur einer Ja-Stimme → zu wenig
    Game.Tile t3 = openPlain(g, 210_000, 3);
    g.report(d, t3.id, 220_000);
    Game.Vote v4 = g.votes.get(0);
    g.castVote(a, v4.id, true, 221_000);
    g.tick(220_000 + 31_000);
    ok(Game.OPEN.equals(t3.state), "Nur 1 Ja-Stimme reicht nicht");
  }

  static void insiderAndLimits(List<Game.LibEvent> lib) {
    Game g = started(lib, 4, 3);
    Game.Tile withName = null;
    for (Game.Tile t : g.tiles) if (!t.subjects.isEmpty() && t.special.isEmpty()) withName = t;
    ok(withName != null, "Es gibt Kacheln mit Namen");
    g.bellNow(11_000);
    Game.Player picker = g.player(g.pickerId);
    g.pick(picker, withName.id, 11_000);
    Game.Player subject = g.player(withName.subjects.get(0));
    String e = g.trade(subject, withName.id, true, true, 1, 40_000);
    ok(e != null && e.contains("Insider"), "Betroffener darf keine JA-Aktien kaufen");
    ok(g.trade(subject, withName.id, true, false, 1, 40_000) != null, "… und auch keine NEIN-Aktien (sonst einfach nicht tun)");
    Game.Player other = null;
    for (Game.Player p : g.players) if (!withName.subjects.contains(p.id)) other = p;
    other.cash = 100_000;
    ok(g.trade(other, withName.id, true, true, 25, 40_000) == null, "25 Aktien gehen");
    ok(g.trade(other, withName.id, true, true, 1, 40_000).contains("Höchstens"), "26. Aktie geht nicht");
    // Eilmeldung bei +15 in 2 Minuten
    boolean eil = false;
    for (Game.News n : g.news) if ("eil".equals(n.kind)) eil = true;
    ok(eil, "Großer Kurssprung erzeugt Eilmeldung");
    Map<String, Object> qt = g.quote(other, withName.id, true, false, 5, 41_000);
    ok(qt.get("amount") instanceof Long && (Long) qt.get("amount") > 0, "Preis-Vorschau liefert Betrag");
  }

  static void specials(List<Game.LibEvent> lib) {
    Game g = started(lib, 3, 4);
    // eine normale Kachel öffnen, damit der Crash etwas trifft
    Game.Tile normal = openPlain(g, 11_000, 1);
    Game.Tile dbl = null;
    Game.Tile crash = null;
    for (Game.Tile t : g.tiles) {
      if ("double".equals(t.special) && dbl == null) dbl = t;
      if ("crash".equals(t.special)) crash = t;
    }
    // Kategorie der normalen Kachel crashen lassen: Crash öffnen
    int before = g.price(normal);
    g.bellNow(20_000);
    g.pick(g.player(g.pickerId), crash.id, 20_000);
    boolean crashNews = false;
    for (Game.News n : g.news) if ("crash".equals(n.kind)) crashNews = true;
    ok(crashNews, "Börsencrash wird gemeldet");
    ok(g.price(normal) == Math.max(1, before - 20) || g.price(crash) < (int) Math.round(Market.startPrice(crash.row) * 100), "Crash senkt Kurse um 20");
    // Doppel-Dividende
    g.bellNow(30_000);
    g.pick(g.player(g.pickerId), dbl.id, 30_000);
    Game.Player buyer = null;
    for (Game.Player p : g.players) if (!dbl.subjects.contains(p.id)) buyer = p;
    ok(g.trade(buyer, dbl.id, true, true, 3, 60_000) == null, "JA auf Doppel-Dividende kaufen");
    long c = buyer.cash;
    g.hostResolve(dbl.id, true, 70_000);
    eq(buyer.cash - c, 600, "Doppel-Dividende zahlt 200 pro Aktie");
  }

  static void cancelAndKick(List<Game.LibEvent> lib) {
    Game g = started(lib, 4, 5);
    Game.Tile t = openPlain(g, 11_000, 2);
    Game.Player a = g.players.get(0);
    long start = a.cash;
    g.trade(a, t.id, true, true, 7, 40_000);
    g.trade(a, t.id, false, true, 2, 41_000);
    ok(a.cash < start, "Gekauft");
    g.cancelTile(t.id, 50_000);
    eq(a.cash, start, "Streichen erstattet den Einsatz genau");
    ok(Game.CANCELLED.equals(t.state), "Kachel gestrichen");
    Game.Player gone = g.players.get(3);
    ok(g.kick(gone.id, 60_000) == null && g.players.size() == 3, "Spieler entfernen");
  }

  static void closingAndFinale(List<Game.LibEvent> lib) {
    Game g = started(lib, 3, 6);
    Game.Tile t = openPlain(g, 11_000, 1);
    Game.Player a = g.players.get(0);
    Game.Player b = g.players.get(1);
    Game.Player c = g.players.get(2);
    g.trade(a, t.id, true, false, 5, 40_000);
    long aCash = a.cash;
    g.tick(g.closeAt + 1);
    ok(Game.CLOSED.equals(g.phase), "Schlussglocke schließt den Handel");
    ok(Game.NOT_HAPPENED.equals(t.state), "Offene Ereignisse gelten als nicht passiert");
    eq(a.cash - aCash, 500, "NEIN zahlt bei Schlussglocke aus");
    ok(g.trade(a, t.id, true, true, 1, g.closeAt + 2) != null, "Kein Handel nach Schluss");
    List<Object> answers = new ArrayList<>(Arrays.asList("Tom", "Lisa", "Ben"));
    ok(g.hostFinalQuestion("Wer geht als Letztes?", answers, g.closeAt + 10) == null, "Finale Frage stellen");
    ok(g.finalBet(a, 1, a.cash + 1) != null, "Mehr setzen als man hat geht nicht");
    ok(g.finalBet(a, 1, 300) == null, "A setzt 300 auf Lisa");
    ok(g.finalBet(b, 0, 200) == null, "B setzt 200 auf Tom");
    long ac = a.cash;
    long bc = b.cash;
    long cc = c.cash;
    ok(g.hostFinalAnswer(1, g.closeAt + 20) == null, "Richtige Antwort eintragen");
    ok(Game.FINALE_REVEAL.equals(g.phase), "Auflösung beginnt");
    eq(g.finale.order.size(), 3, "Reihenfolge enthält alle");
    // vom letzten zum ersten: erster in der Reihenfolge hat am wenigsten
    long first = g.player(g.finale.order.get(0)).cash;
    for (Game.Player p : g.players) ok(p.cash >= first, "Auflösung beginnt beim Letzten");
    for (int i = 0; i < 4; i++) g.revealNext(g.closeAt + 30 + i);
    eq(a.cash - ac, 300, "Richtige Wette verdoppelt den Einsatz");
    eq(bc - b.cash, 200, "Falsche Wette kostet den Einsatz");
    eq(c.cash, cc, "Ohne Wette bleibt alles gleich");
    ok(Game.ENDED.equals(g.phase), "Spiel beendet");
    ok(g.results != null && !Json.list(g.results, "ranking").isEmpty(), "Endstand vorhanden");
  }

  static void persistence(List<Game.LibEvent> lib) {
    Game g = started(lib, 4, 7);
    Game.Tile t = openPlain(g, 11_000, 1);
    g.trade(g.players.get(0), t.id, true, true, 4, 40_000);
    g.report(g.players.get(1), t.id, 41_000);
    g.castVote(g.players.get(2), g.votes.get(0).id, true, 42_000);
    String s1 = Json.write(g.toJson());
    Game g2 = Game.fromJson(Json.obj(s1), lib, new Random(99));
    String s2 = Json.write(g2.toJson());
    ok(s1.equals(s2), "Speichern → Laden → Speichern ergibt denselben Stand");
    eq(g2.price(g2.tile(t.id)), g.price(t), "Kurs nach dem Laden gleich");
    ok(g2.byToken(g.players.get(0).token) != null, "Wiedererkennen per Token nach dem Laden");
    // läuft nach dem Laden weiter
    for (Game.Player p : g2.players) p.connected = true; // nach dem Laden verbinden sich alle neu
    g2.castVote(g2.players.get(3), g2.votes.get(0).id, true, 43_000);
    g2.castVote(g2.players.get(0), g2.votes.get(0).id, true, 43_000);
    ok(Game.HAPPENED.equals(g2.tile(t.id).state), "Abstimmung läuft nach dem Laden weiter");
  }

  static void pauseAndLateJoin(List<Game.LibEvent> lib) {
    Game g = started(lib, 3, 8);
    long close = g.closeAt;
    g.pause(true, 100_000);
    ok(g.trade(g.players.get(0), "t00", true, true, 1, 100_001) != null, "Pause blockiert den Handel");
    g.tick(close + 5);
    ok(Game.RUNNING.equals(g.phase), "Pause hält die Uhr an");
    g.pause(false, 160_000);
    eq(g.closeAt, close + 60_000, "Pause verschiebt das Ende");
    String[] err = new String[1];
    Game.Player late = g.join("Jonas", 170_000, err);
    ok(late != null, "Später einsteigen geht");
    long sum = 0;
    for (Game.Player p : g.players) if (p != late) sum += g.wealth(p);
    eq(late.cash, Math.round((double) sum / 3), "Späteinsteiger bekommt das Durchschnittsvermögen");
  }

  static void customs(List<Game.LibEvent> lib) {
    Game g = newGame(lib, 4, 9);
    Game.Player a = g.players.get(0);
    ok(g.submitCustom(a, "Lisa tanzt auf dem Tisch", 3) == null, "Eigenes Ereignis einreichen");
    ok(g.submitCustom(a, "Ben verliert seinen Schlüssel", 4) == null, "Zweites");
    ok(g.submitCustom(a, "Mia lacht 5 Minuten am Stück", 2) == null, "Drittes");
    ok(g.submitCustom(a, "Noch eins", 1) != null, "Höchstens 3");
    for (Game.Custom c : g.customs) g.approveCustom(c.id, true);
    g.settings.family = true;
    ok(g.start(10_000) == null, "Start mit eigenen Ereignissen");
    ok(g.categories.contains(Game.CUSTOM_CAT), "Spalte „Eure Ereignisse“ ist dabei");
    Game.Tile lisa = null;
    for (Game.Tile t : g.tiles) if (t.text.equals("Lisa tanzt auf dem Tisch")) lisa = t;
    ok(lisa != null && lisa.row == 3, "Eigenes Ereignis liegt in der gewünschten Zeile");
    ok(lisa != null && lisa.subjects.contains(g.players.get(1).id), "Lisa wird als Betroffene erkannt");
    // Familienmodus
    for (Game.Tile t : g.tiles) {
      if (t.custom) continue;
      for (Game.LibEvent e : lib) {
        if (!e.family && t.text.equals(e.text)) ok(false, "Familienmodus filtert: " + t.text);
      }
    }
    ok(true, "Familienmodus geprüft");
  }

  static void json() {
    String s = "{\"a\":[1,2.5,\"x\\\"y\",true,null,{\"b\":\"ü\\u00e4\"}],\"c\":-3}";
    Map<String, Object> m = Json.obj(s);
    ok(Json.write(m).equals("{\"a\":[1,2.5,\"x\\\"y\",true,null,{\"b\":\"üä\"}],\"c\":-3}"), "JSON hin und zurück");
  }
}
