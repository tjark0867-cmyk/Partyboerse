package de.partyboerse.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Lädt die Ereignis-Bibliothek (assets/web/events.json) */
public final class Library {
  private Library() {}

  @SuppressWarnings("unchecked")
  public static List<Game.LibEvent> parse(String json) {
    List<Game.LibEvent> out = new ArrayList<>();
    Object root = Json.parse(json);
    List<Object> list = root instanceof Map ? Json.list((Map<String, Object>) root, "events") : (List<Object>) root;
    for (Object o : list) {
      Map<String, Object> e = (Map<String, Object>) o;
      int rarity = (int) Json.num(e, "r", 100);
      int row = Math.max(0, Math.min(Game.ROWS - 1, rarity / 100 - 1));
      out.add(new Game.LibEvent(Json.str(e, "c", "ueberraschung"), row, Json.bool(e, "f", true), Json.str(e, "t", "")));
    }
    return out;
  }
}
