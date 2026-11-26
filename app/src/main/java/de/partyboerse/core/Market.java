package de.partyboerse.core;

/**
 * Marktmacher nach LMSR (Logarithmic Market Scoring Rule) für JA/NEIN-Aktien.
 *
 * Mengen q werden in Aktien gezählt; eine Aktie zahlt bei Auflösung 1 Einheit = 100 Partytaler.
 * Kosten C(qJ, qN) = b · ln(e^(qJ/b) + e^(qN/b)), JA-Preis = e^(qJ/b) / (e^(qJ/b) + e^(qN/b)).
 * Ein Kauf kostet (C(nachher) − C(vorher)) · 100 PT, aufgerundet; ein Verkauf bringt den Betrag abgerundet.
 *
 * b ist die Liquidität in Aktien: Je kleiner, desto stärker bewegen Käufe den Kurs.
 * Mit b = 20 bewegen 10 Aktien den Kurs von 50 auf etwa 62.
 */
public final class Market {
  private Market() {}

  public static final int PAYOUT = 100;

  /** Kostenfunktion (numerisch stabil) */
  public static double cost(double qYes, double qNo, double b) {
    double m = Math.max(qYes, qNo);
    return m + b * Math.log(Math.exp((qYes - m) / b) + Math.exp((qNo - m) / b));
  }

  /** JA-Wahrscheinlichkeit 0..1 */
  public static double priceYes(double qYes, double qNo, double b) {
    return 1.0 / (1.0 + Math.exp((qNo - qYes) / b));
  }

  /** Kurs zur Anzeige: 1..99 */
  public static int displayYes(double qYes, double qNo, double b) {
    long p = Math.round(priceYes(qYes, qNo, b) * 100.0);
    return (int) Math.max(1, Math.min(99, p));
  }

  /** qJ für einen gewünschten Startkurs p (0..1) bei qN = 0 */
  public static double qYesForPrice(double p, double qNo, double b) {
    double c = Math.max(0.01, Math.min(0.99, p));
    return qNo + b * Math.log(c / (1.0 - c));
  }

  /** Kaufpreis in PT für n Aktien der Seite (yes=true → JA) */
  public static long buyCost(double qYes, double qNo, double b, boolean yes, int n) {
    double before = cost(qYes, qNo, b);
    double after = yes ? cost(qYes + n, qNo, b) : cost(qYes, qNo + n, b);
    return (long) Math.ceil((after - before) * PAYOUT - 1e-7);
  }

  /** Verkaufserlös in PT für n Aktien der Seite */
  public static long sellProceeds(double qYes, double qNo, double b, boolean yes, int n) {
    double before = cost(qYes, qNo, b);
    double after = yes ? cost(qYes - n, qNo, b) : cost(qYes, qNo - n, b);
    return Math.max(0, (long) Math.floor((before - after) * PAYOUT + 1e-7));
  }

  /** Startkurs je Zeile (Wert 100–500): 100 → 70, 200 → 50, 300 → 35, 400 → 20, 500 → 10 */
  public static double startPrice(int row) {
    switch (row) {
      case 0: return 0.70;
      case 1: return 0.50;
      case 2: return 0.35;
      case 3: return 0.20;
      default: return 0.10;
    }
  }
}
