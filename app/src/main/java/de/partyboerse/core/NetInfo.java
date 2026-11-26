package de.partyboerse.core;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Lokale IPv4-Adressen (WLAN, Hotspot, LAN) für den Beitritts-Link */
public final class NetInfo {
  private NetInfo() {}

  public static List<Map<String, Object>> addresses() {
    List<Map<String, Object>> out = new ArrayList<>();
    try {
      for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        try {
          if (!ni.isUp() || ni.isLoopback()) continue;
        } catch (Exception e) {
          continue;
        }
        String name = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
        // Mobilfunk-Schnittstellen sind von anderen Handys aus nicht erreichbar
        if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy") || name.startsWith("tun") || name.startsWith("docker")
            || name.startsWith("veth") || name.startsWith("br-")) continue;
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
          if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
          String ip = a.getHostAddress();
          out.add(Json.m("ip", ip, "name", name, "label", label(name, ip), "score", score(name, ip)));
        }
      }
    } catch (Exception ignored) {
      // keine Netzwerke
    }
    out.sort((x, y) -> Long.compare(Json.num(y, "score", 0), Json.num(x, "score", 0)));
    return out;
  }

  private static String label(String name, String ip) {
    if (name.startsWith("ap") || name.startsWith("swlan") || ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.")) return "Hotspot (" + ip + ")";
    if (name.startsWith("wlan") || name.startsWith("wl")) return "WLAN (" + ip + ")";
    if (name.startsWith("eth") || name.startsWith("en")) return "Kabel/LAN (" + ip + ")";
    return name + " (" + ip + ")";
  }

  private static long score(String name, String ip) {
    long s = 0;
    if (ip.startsWith("192.168.")) s += 30;
    else if (ip.startsWith("10.")) s += 20;
    else if (ip.matches("^172\\.(1[6-9]|2\\d|3[01])\\..*")) s += 15;
    if (name.startsWith("wlan") || name.startsWith("wl")) s += 10;
    if (name.startsWith("ap") || name.startsWith("swlan")) s += 8;
    return s;
  }
}
