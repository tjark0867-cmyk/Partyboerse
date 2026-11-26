package de.partyboerse.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * QR-Code-Erzeuger (Byte-Modus, Fehlerkorrektur M, Versionen 1–40) ohne Abhängigkeiten.
 * Aufbau nach ISO/IEC 18004; reicht für die Beitritts-Adresse (Version 3–5).
 */
public final class Qr {
  public final int size;
  private final boolean[][] modules;
  private final boolean[][] isFunction;
  private final int version;

  // Index 0 unbenutzt; Fehlerkorrektur Stufe M
  private static final int[] ECC_PER_BLOCK_M = {
    -1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
    26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28};
  private static final int[] NUM_BLOCKS_M = {
    -1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
    17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49};
  private static final int ECL_FORMAT_BITS_M = 0;

  public static Qr encode(String text) {
    byte[] data = text.getBytes(StandardCharsets.UTF_8);
    for (int ver = 1; ver <= 40; ver++) {
      int capacityBits = numDataCodewords(ver) * 8;
      int countBits = ver <= 9 ? 8 : 16;
      int needed = 4 + countBits + data.length * 8;
      if (needed <= capacityBits) return new Qr(ver, data);
    }
    throw new IllegalArgumentException("Text zu lang für einen QR-Code");
  }

  public boolean get(int x, int y) {
    return x >= 0 && x < size && y >= 0 && y < size && modules[y][x];
  }

  public int version() {
    return version;
  }

  private Qr(int ver, byte[] data) {
    version = ver;
    size = ver * 4 + 17;
    modules = new boolean[size][size];
    isFunction = new boolean[size][size];
    drawFunctionPatterns();
    byte[] all = addEccAndInterleave(encodeData(ver, data));
    drawCodewords(all);
    int best = 0;
    long minPenalty = Long.MAX_VALUE;
    for (int m = 0; m < 8; m++) {
      applyMask(m);
      drawFormatBits(m);
      long p = penalty();
      if (p < minPenalty) {
        minPenalty = p;
        best = m;
      }
      applyMask(m); // rückgängig (XOR)
    }
    applyMask(best);
    drawFormatBits(best);
  }

  // ---------- Daten ----------

  private static byte[] encodeData(int ver, byte[] data) {
    BitBuf bb = new BitBuf();
    bb.append(0x4, 4); // Byte-Modus
    bb.append(data.length, ver <= 9 ? 8 : 16);
    for (byte b : data) bb.append(b & 0xFF, 8);
    int capacity = numDataCodewords(ver) * 8;
    bb.append(0, Math.min(4, capacity - bb.len));
    bb.append(0, (8 - bb.len % 8) % 8);
    for (int pad = 0xEC; bb.len < capacity; pad ^= 0xEC ^ 0x11) bb.append(pad, 8);
    byte[] out = new byte[capacity / 8];
    for (int i = 0; i < bb.len; i++) if (bb.get(i)) out[i >>> 3] |= (byte) (1 << (7 - (i & 7)));
    return out;
  }

  private static final class BitBuf {
    boolean[] bits = new boolean[64];
    int len;

    void append(int val, int n) {
      for (int i = n - 1; i >= 0; i--) {
        if (len == bits.length) bits = java.util.Arrays.copyOf(bits, len * 2);
        bits[len++] = ((val >>> i) & 1) != 0;
      }
    }

    boolean get(int i) {
      return bits[i];
    }
  }

  private static int numRawDataModules(int ver) {
    int result = (16 * ver + 128) * ver + 64;
    if (ver >= 2) {
      int numAlign = ver / 7 + 2;
      result -= (25 * numAlign - 10) * numAlign - 55;
      if (ver >= 7) result -= 36;
    }
    return result;
  }

  private static int numDataCodewords(int ver) {
    return numRawDataModules(ver) / 8 - ECC_PER_BLOCK_M[ver] * NUM_BLOCKS_M[ver];
  }

  private byte[] addEccAndInterleave(byte[] data) {
    int numBlocks = NUM_BLOCKS_M[version];
    int blockEccLen = ECC_PER_BLOCK_M[version];
    int rawCodewords = numRawDataModules(version) / 8;
    int numShortBlocks = numBlocks - rawCodewords % numBlocks;
    int shortBlockLen = rawCodewords / numBlocks;
    byte[] div = rsDivisor(blockEccLen);
    List<byte[]> blocks = new ArrayList<>();
    for (int i = 0, k = 0; i < numBlocks; i++) {
      int datLen = shortBlockLen - blockEccLen + (i < numShortBlocks ? 0 : 1);
      byte[] dat = java.util.Arrays.copyOfRange(data, k, k + datLen);
      k += datLen;
      byte[] ecc = rsRemainder(dat, div);
      byte[] block = new byte[shortBlockLen + 1];
      System.arraycopy(dat, 0, block, 0, datLen);
      // Kurze Blöcke bekommen eine Lücke vor dem ECC-Teil
      int eccStart = shortBlockLen + 1 - blockEccLen;
      System.arraycopy(ecc, 0, block, eccStart, blockEccLen);
      blocks.add(block);
    }
    byte[] result = new byte[rawCodewords];
    int r = 0;
    for (int i = 0; i < shortBlockLen + 1; i++) {
      for (int j = 0; j < blocks.size(); j++) {
        if (i != shortBlockLen - blockEccLen || j >= numShortBlocks) result[r++] = blocks.get(j)[i];
      }
    }
    return result;
  }

  private static byte[] rsDivisor(int degree) {
    byte[] result = new byte[degree];
    result[degree - 1] = 1;
    int root = 1;
    for (int i = 0; i < degree; i++) {
      for (int j = 0; j < result.length; j++) {
        result[j] = (byte) gfMul(result[j] & 0xFF, root);
        if (j + 1 < result.length) result[j] ^= result[j + 1];
      }
      root = gfMul(root, 0x02);
    }
    return result;
  }

  private static byte[] rsRemainder(byte[] data, byte[] div) {
    byte[] result = new byte[div.length];
    for (byte b : data) {
      int factor = (b ^ result[0]) & 0xFF;
      System.arraycopy(result, 1, result, 0, result.length - 1);
      result[result.length - 1] = 0;
      for (int i = 0; i < result.length; i++) result[i] ^= (byte) gfMul(div[i] & 0xFF, factor);
    }
    return result;
  }

  private static int gfMul(int x, int y) {
    int z = 0;
    for (int i = 7; i >= 0; i--) {
      z = (z << 1) ^ ((z >>> 7) * 0x11D);
      z ^= ((y >>> i) & 1) * x;
    }
    return z & 0xFF;
  }

  // ---------- Muster ----------

  private void setFn(int x, int y, boolean dark) {
    modules[y][x] = dark;
    isFunction[y][x] = true;
  }

  private void drawFunctionPatterns() {
    for (int i = 0; i < size; i++) {
      setFn(6, i, i % 2 == 0);
      setFn(i, 6, i % 2 == 0);
    }
    drawFinder(3, 3);
    drawFinder(size - 4, 3);
    drawFinder(3, size - 4);
    int[] pos = alignmentPositions();
    int n = pos.length;
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        if ((i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0)) continue;
        for (int dy = -2; dy <= 2; dy++)
          for (int dx = -2; dx <= 2; dx++) setFn(pos[i] + dx, pos[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
      }
    }
    drawFormatBits(0);
    if (version >= 7) {
      int rem = version;
      for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
      int bits = version << 12 | rem;
      for (int i = 0; i < 18; i++) {
        boolean bit = ((bits >>> i) & 1) != 0;
        int a = size - 11 + i % 3;
        int b = i / 3;
        setFn(a, b, bit);
        setFn(b, a, bit);
      }
    }
  }

  private void drawFinder(int x, int y) {
    for (int dy = -4; dy <= 4; dy++) {
      for (int dx = -4; dx <= 4; dx++) {
        int dist = Math.max(Math.abs(dx), Math.abs(dy));
        int xx = x + dx;
        int yy = y + dy;
        if (xx >= 0 && xx < size && yy >= 0 && yy < size) setFn(xx, yy, dist != 2 && dist != 4);
      }
    }
  }

  private int[] alignmentPositions() {
    if (version == 1) return new int[0];
    int numAlign = version / 7 + 2;
    int step = (version == 32) ? 26 : (version * 4 + numAlign * 2 + 1) / (numAlign * 2 - 2) * 2;
    int[] result = new int[numAlign];
    result[0] = 6;
    for (int i = result.length - 1, pos = size - 7; i >= 1; i--, pos -= step) result[i] = pos;
    return result;
  }

  private void drawFormatBits(int mask) {
    int data = ECL_FORMAT_BITS_M << 3 | mask;
    int rem = data;
    for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
    int bits = (data << 10 | rem) ^ 0x5412;
    for (int i = 0; i <= 5; i++) setFn(8, i, bit(bits, i));
    setFn(8, 7, bit(bits, 6));
    setFn(8, 8, bit(bits, 7));
    setFn(7, 8, bit(bits, 8));
    for (int i = 9; i < 15; i++) setFn(14 - i, 8, bit(bits, i));
    for (int i = 0; i < 8; i++) setFn(size - 1 - i, 8, bit(bits, i));
    for (int i = 8; i < 15; i++) setFn(8, size - 15 + i, bit(bits, i));
    setFn(8, size - 8, true);
  }

  private static boolean bit(int x, int i) {
    return ((x >>> i) & 1) != 0;
  }

  private void drawCodewords(byte[] data) {
    int i = 0;
    for (int right = size - 1; right >= 1; right -= 2) {
      if (right == 6) right = 5;
      for (int vert = 0; vert < size; vert++) {
        for (int j = 0; j < 2; j++) {
          int x = right - j;
          boolean upward = ((right + 1) & 2) == 0;
          int y = upward ? size - 1 - vert : vert;
          if (!isFunction[y][x] && i < data.length * 8) {
            modules[y][x] = bit(data[i >>> 3] & 0xFF, 7 - (i & 7));
            i++;
          }
        }
      }
    }
  }

  private void applyMask(int mask) {
    for (int y = 0; y < size; y++) {
      for (int x = 0; x < size; x++) {
        boolean invert;
        switch (mask) {
          case 0: invert = (x + y) % 2 == 0; break;
          case 1: invert = y % 2 == 0; break;
          case 2: invert = x % 3 == 0; break;
          case 3: invert = (x + y) % 3 == 0; break;
          case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
          case 5: invert = x * y % 2 + x * y % 3 == 0; break;
          case 6: invert = (x * y % 2 + x * y % 3) % 2 == 0; break;
          default: invert = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
        }
        modules[y][x] ^= invert & !isFunction[y][x];
      }
    }
  }

  /** Vereinfachte Strafpunkte (Läufe, 2×2-Blöcke, Hell/Dunkel-Verhältnis) – nur für die Maskenwahl */
  private long penalty() {
    long result = 0;
    for (int y = 0; y < size; y++) {
      int run = 1;
      for (int x = 1; x < size; x++) {
        if (modules[y][x] == modules[y][x - 1]) {
          run++;
          if (run == 5) result += 3;
          else if (run > 5) result++;
        } else run = 1;
      }
    }
    for (int x = 0; x < size; x++) {
      int run = 1;
      for (int y = 1; y < size; y++) {
        if (modules[y][x] == modules[y - 1][x]) {
          run++;
          if (run == 5) result += 3;
          else if (run > 5) result++;
        } else run = 1;
      }
    }
    for (int y = 0; y < size - 1; y++)
      for (int x = 0; x < size - 1; x++) {
        boolean c = modules[y][x];
        if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) result += 3;
      }
    int dark = 0;
    for (boolean[] row : modules) for (boolean b : row) if (b) dark++;
    int total = size * size;
    int k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1;
    result += Math.max(0, k) * 10L;
    return result;
  }

  /** SVG mit Ruhezone (4 Module), schwarz auf weiß */
  public String toSvg() {
    int border = 4;
    int dim = size + border * 2;
    StringBuilder sb = new StringBuilder();
    sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(dim).append(' ').append(dim)
        .append("\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"#000\" d=\"");
    for (int y = 0; y < size; y++)
      for (int x = 0; x < size; x++)
        if (modules[y][x]) sb.append('M').append(x + border).append(',').append(y + border).append("h1v1h-1z");
    sb.append("\"/></svg>");
    return sb.toString();
  }
}
