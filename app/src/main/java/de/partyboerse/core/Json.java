package de.partyboerse.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kleiner JSON-Parser/-Schreiber ohne Abhängigkeiten (läuft gleich auf Android und am PC).
 * Objekte → LinkedHashMap, Arrays → ArrayList, Zahlen → Long (ganzzahlig) oder Double.
 */
public final class Json {
  private Json() {}

  // ---------- Schreiben ----------

  public static String write(Object o) {
    StringBuilder sb = new StringBuilder(256);
    write(sb, o);
    return sb.toString();
  }

  @SuppressWarnings("unchecked")
  private static void write(StringBuilder sb, Object o) {
    if (o == null) {
      sb.append("null");
    } else if (o instanceof String) {
      quote(sb, (String) o);
    } else if (o instanceof Boolean) {
      sb.append(((Boolean) o) ? "true" : "false");
    } else if (o instanceof Double || o instanceof Float) {
      double d = ((Number) o).doubleValue();
      if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
      else if (d == Math.rint(d) && Math.abs(d) < 1e15) sb.append((long) d);
      else sb.append(d);
    } else if (o instanceof Number) {
      sb.append(((Number) o).longValue());
    } else if (o instanceof Map) {
      sb.append('{');
      boolean first = true;
      for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) {
        if (!first) sb.append(',');
        first = false;
        quote(sb, e.getKey());
        sb.append(':');
        write(sb, e.getValue());
      }
      sb.append('}');
    } else if (o instanceof List) {
      sb.append('[');
      boolean first = true;
      for (Object v : (List<Object>) o) {
        if (!first) sb.append(',');
        first = false;
        write(sb, v);
      }
      sb.append(']');
    } else if (o instanceof long[]) {
      long[] a = (long[]) o;
      sb.append('[');
      for (int i = 0; i < a.length; i++) {
        if (i > 0) sb.append(',');
        sb.append(a[i]);
      }
      sb.append(']');
    } else {
      quote(sb, o.toString());
    }
  }

  private static void quote(StringBuilder sb, String s) {
    sb.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"': sb.append("\\\""); break;
        case '\\': sb.append("\\\\"); break;
        case '\n': sb.append("\\n"); break;
        case '\r': sb.append("\\r"); break;
        case '\t': sb.append("\\t"); break;
        default:
          if (c < 0x20 || c == 0x2028 || c == 0x2029) sb.append(String.format("\\u%04x", (int) c));
          else sb.append(c);
      }
    }
    sb.append('"');
  }

  // ---------- Lesen ----------

  public static Object parse(String s) {
    Parser p = new Parser(s);
    p.ws();
    Object v = p.value();
    p.ws();
    if (p.i != s.length()) throw new IllegalArgumentException("JSON: Zeichen nach dem Ende bei " + p.i);
    return v;
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> obj(String s) {
    Object o = parse(s);
    if (!(o instanceof Map)) throw new IllegalArgumentException("JSON: kein Objekt");
    return (Map<String, Object>) o;
  }

  private static final class Parser {
    final String s;
    int i;

    Parser(String s) {
      this.s = s;
    }

    void ws() {
      while (i < s.length()) {
        char c = s.charAt(i);
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
        else break;
      }
    }

    Object value() {
      if (i >= s.length()) throw err("unerwartetes Ende");
      char c = s.charAt(i);
      switch (c) {
        case '{': return object();
        case '[': return array();
        case '"': return string();
        case 't': lit("true"); return Boolean.TRUE;
        case 'f': lit("false"); return Boolean.FALSE;
        case 'n': lit("null"); return null;
        default: return number();
      }
    }

    void lit(String w) {
      if (!s.startsWith(w, i)) throw err("erwartet " + w);
      i += w.length();
    }

    Map<String, Object> object() {
      Map<String, Object> m = new LinkedHashMap<>();
      i++;
      ws();
      if (peek() == '}') {
        i++;
        return m;
      }
      for (;;) {
        ws();
        if (peek() != '"') throw err("Schlüssel erwartet");
        String k = string();
        ws();
        if (peek() != ':') throw err("':' erwartet");
        i++;
        ws();
        m.put(k, value());
        ws();
        char c = peek();
        i++;
        if (c == '}') return m;
        if (c != ',') throw err("',' oder '}' erwartet");
      }
    }

    List<Object> array() {
      List<Object> l = new ArrayList<>();
      i++;
      ws();
      if (peek() == ']') {
        i++;
        return l;
      }
      for (;;) {
        ws();
        l.add(value());
        ws();
        char c = peek();
        i++;
        if (c == ']') return l;
        if (c != ',') throw err("',' oder ']' erwartet");
      }
    }

    String string() {
      i++;
      StringBuilder sb = new StringBuilder();
      for (;;) {
        if (i >= s.length()) throw err("Text nicht beendet");
        char c = s.charAt(i++);
        if (c == '"') return sb.toString();
        if (c != '\\') {
          sb.append(c);
          continue;
        }
        char e = s.charAt(i++);
        switch (e) {
          case '"': sb.append('"'); break;
          case '\\': sb.append('\\'); break;
          case '/': sb.append('/'); break;
          case 'b': sb.append('\b'); break;
          case 'f': sb.append('\f'); break;
          case 'n': sb.append('\n'); break;
          case 'r': sb.append('\r'); break;
          case 't': sb.append('\t'); break;
          case 'u':
            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
            i += 4;
            break;
          default: throw err("unbekanntes Escape");
        }
      }
    }

    Object number() {
      int start = i;
      if (peek() == '-') i++;
      boolean frac = false;
      while (i < s.length()) {
        char c = s.charAt(i);
        if (c >= '0' && c <= '9') i++;
        else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
          frac = true;
          i++;
        } else break;
      }
      String t = s.substring(start, i);
      if (t.isEmpty() || t.equals("-")) throw err("Zahl erwartet");
      if (!frac) {
        try {
          return Long.parseLong(t);
        } catch (NumberFormatException ignored) {
          // sehr große Zahl → Double
        }
      }
      return Double.parseDouble(t);
    }

    char peek() {
      if (i >= s.length()) throw err("unerwartetes Ende");
      return s.charAt(i);
    }

    IllegalArgumentException err(String m) {
      return new IllegalArgumentException("JSON: " + m + " bei Position " + i);
    }
  }

  // ---------- Bequeme Zugriffe ----------

  public static String str(Map<String, Object> m, String k, String def) {
    Object v = m.get(k);
    return v instanceof String ? (String) v : def;
  }

  public static long num(Map<String, Object> m, String k, long def) {
    Object v = m.get(k);
    return v instanceof Number ? ((Number) v).longValue() : def;
  }

  public static double dbl(Map<String, Object> m, String k, double def) {
    Object v = m.get(k);
    return v instanceof Number ? ((Number) v).doubleValue() : def;
  }

  public static boolean bool(Map<String, Object> m, String k, boolean def) {
    Object v = m.get(k);
    return v instanceof Boolean ? (Boolean) v : def;
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> map(Map<String, Object> m, String k) {
    Object v = m.get(k);
    return v instanceof Map ? (Map<String, Object>) v : new LinkedHashMap<>();
  }

  @SuppressWarnings("unchecked")
  public static List<Object> list(Map<String, Object> m, String k) {
    Object v = m.get(k);
    return v instanceof List ? (List<Object>) v : new ArrayList<>();
  }

  /** Map-Baukasten: Json.m("a", 1, "b", "x") */
  public static Map<String, Object> m(Object... kv) {
    Map<String, Object> r = new LinkedHashMap<>();
    for (int k = 0; k + 1 < kv.length; k += 2) r.put((String) kv[k], kv[k + 1]);
    return r;
  }
}
