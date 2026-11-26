package de.partyboerse.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Führt die komplette Test-Suite (Markt, Ablauf, Abstimmungen, Finale, Speichern) in Gradle aus */
public class GameTest {
  @Test
  public void alleSpielregeln() throws Exception {
    assertEquals("Fehler in der Spiellogik – Details stehen in der Ausgabe", 0, GameTestSuite.run("src/main/assets/web/events.json"));
  }
}
