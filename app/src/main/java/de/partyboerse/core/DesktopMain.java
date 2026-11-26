package de.partyboerse.core;

import java.io.File;
import java.nio.file.Files;

/**
 * Startet den Partybörse-Server am PC (zum Testen ohne Android):
 * java -cp … de.partyboerse.core.DesktopMain [assets-ordner] [daten-ordner]
 */
public final class DesktopMain {
  private DesktopMain() {}

  public static void main(String[] args) throws Exception {
    File assets = new File(args.length > 0 ? args[0] : "app/src/main/assets");
    File data = new File(args.length > 1 ? args[1] : System.getProperty("java.io.tmpdir") + "/partyboerse");
    Hub hub = new Hub(path -> Files.readAllBytes(new File(assets, path).toPath()), data);
    hub.start();
    System.out.println("Partybörse läuft: http://127.0.0.1:" + Hub.PORT + "/board");
    System.out.println("Gastgeber:      http://127.0.0.1:" + Hub.PORT + "/host?key=" + hub.hostKey());
    Runtime.getRuntime().addShutdownHook(new Thread(hub::stop));
    Thread.currentThread().join();
  }
}
