package de.partyboerse.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Schlanker HTTP/1.1- und WebSocket-Server (RFC 6455) ohne Abhängigkeiten.
 * Ein Thread pro Verbindung – für eine Party mit bis zu 16 Handys völlig ausreichend.
 */
public final class WebServer {

  public interface Handler {
    Response http(Request r);

    void wsOpen(Ws ws, Request r);

    void wsText(Ws ws, String text);

    void wsClose(Ws ws);
  }

  public static final class Request {
    public String method;
    public String path;
    public Map<String, String> params = new LinkedHashMap<>();
    public Map<String, String> headers = new LinkedHashMap<>();
    public String remote;

    public String param(String k) {
      return params.get(k);
    }
  }

  public static final class Response {
    public int status = 200;
    public String type = "text/plain; charset=utf-8";
    public byte[] body = new byte[0];
    public Map<String, String> headers = new LinkedHashMap<>();

    public static Response text(int status, String text) {
      Response r = new Response();
      r.status = status;
      r.body = text.getBytes(StandardCharsets.UTF_8);
      return r;
    }

    public static Response bytes(String type, byte[] body) {
      Response r = new Response();
      r.type = type;
      r.body = body;
      return r;
    }

    public static Response redirect(String to) {
      Response r = text(302, "");
      r.headers.put("Location", to);
      return r;
    }
  }

  /** Eine WebSocket-Verbindung */
  public static final class Ws {
    private final Socket socket;
    private final OutputStream out;
    volatile boolean open = true;
    /** frei nutzbar für den Handler (Rolle, Spieler-ID …) */
    public volatile String role = "";
    public volatile String playerId;
    public final String remote;

    Ws(Socket socket, OutputStream out, String remote) {
      this.socket = socket;
      this.out = out;
      this.remote = remote;
    }

    public boolean isOpen() {
      return open;
    }

    public void send(String text) {
      if (!open) return;
      byte[] data = text.getBytes(StandardCharsets.UTF_8);
      try {
        synchronized (out) {
          writeFrame(out, 0x1, data);
          out.flush();
        }
      } catch (IOException e) {
        close();
      }
    }

    void ping() {
      if (!open) return;
      try {
        synchronized (out) {
          writeFrame(out, 0x9, new byte[0]);
          out.flush();
        }
      } catch (IOException e) {
        close();
      }
    }

    public void close() {
      open = false;
      try {
        socket.close();
      } catch (IOException ignored) {
        // egal
      }
    }
  }

  private final int port;
  private final Handler handler;
  private ServerSocket server;
  private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
    Thread t = new Thread(r, "pb-conn");
    t.setDaemon(true);
    return t;
  });
  private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "pb-ping");
    t.setDaemon(true);
    return t;
  });
  private final Set<Ws> sockets = ConcurrentHashMap.newKeySet();
  private final Set<Socket> all = ConcurrentHashMap.newKeySet();
  private volatile boolean running;

  public WebServer(int port, Handler handler) {
    this.port = port;
    this.handler = handler;
  }

  public synchronized void start() throws IOException {
    if (running) return;
    server = new ServerSocket();
    server.setReuseAddress(true);
    server.bind(new InetSocketAddress(port));
    running = true;
    Thread acceptor = new Thread(this::acceptLoop, "pb-accept");
    acceptor.setDaemon(true);
    acceptor.start();
    pinger.scheduleAtFixedRate(() -> {
      for (Ws ws : sockets) ws.ping();
    }, 15, 15, TimeUnit.SECONDS);
  }

  public synchronized void stop() {
    running = false;
    try {
      if (server != null) server.close();
    } catch (IOException ignored) {
      // egal
    }
    for (Socket s : all) {
      try {
        s.close();
      } catch (IOException ignored) {
        // egal
      }
    }
    pinger.shutdownNow();
    pool.shutdownNow();
  }

  private void acceptLoop() {
    while (running) {
      try {
        Socket s = server.accept();
        all.add(s);
        pool.execute(() -> serve(s));
      } catch (IOException e) {
        if (!running) return;
      }
    }
  }

  private void serve(Socket s) {
    Ws ws = null;
    try {
      s.setTcpNoDelay(true);
      s.setSoTimeout(20_000);
      InputStream in = s.getInputStream();
      OutputStream out = s.getOutputStream();
      Request req = readRequest(in, s);
      if (req == null) return;
      String upgrade = req.headers.getOrDefault("upgrade", "");
      if ("websocket".equalsIgnoreCase(upgrade) && req.path.equals("/ws")) {
        String key = req.headers.get("sec-websocket-key");
        if (key == null) return;
        String accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        String resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        // Lesen darf lange dauern; tote Verbindungen fallen über Ping/Timeout raus
        s.setSoTimeout(45_000);
        ws = new Ws(s, out, req.remote);
        sockets.add(ws);
        handler.wsOpen(ws, req);
        readFrames(ws, in, out);
      } else {
        Response r;
        try {
          r = handler.http(req);
        } catch (RuntimeException e) {
          r = Response.text(500, "Fehler: " + e.getMessage());
        }
        writeResponse(out, req, r);
      }
    } catch (Exception e) {
      // Verbindung weg – normal
    } finally {
      if (ws != null) {
        ws.open = false;
        sockets.remove(ws);
        try {
          handler.wsClose(ws);
        } catch (RuntimeException ignored) {
          // egal
        }
      }
      all.remove(s);
      try {
        s.close();
      } catch (IOException ignored) {
        // egal
      }
    }
  }

  private static Request readRequest(InputStream in, Socket s) throws IOException {
    ByteArrayOutputStream head = new ByteArrayOutputStream();
    int state = 0;
    while (state < 4) {
      int b = in.read();
      if (b < 0) return null;
      head.write(b);
      if (head.size() > 16_384) return null;
      if ((state == 0 || state == 2) && b == '\r') state++;
      else if ((state == 1 || state == 3) && b == '\n') state++;
      else state = b == '\r' ? 1 : 0;
    }
    String[] lines = head.toString("ISO-8859-1").split("\r\n");
    String[] first = lines[0].split(" ");
    if (first.length < 2) return null;
    Request r = new Request();
    r.method = first[0];
    r.remote = s.getInetAddress() == null ? "" : s.getInetAddress().getHostAddress();
    String target = first[1];
    int q = target.indexOf('?');
    r.path = q >= 0 ? target.substring(0, q) : target;
    if (q >= 0) {
      for (String kv : target.substring(q + 1).split("&")) {
        if (kv.isEmpty()) continue;
        int e = kv.indexOf('=');
        String k = e >= 0 ? kv.substring(0, e) : kv;
        String v = e >= 0 ? kv.substring(e + 1) : "";
        r.params.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
      }
    }
    for (int i = 1; i < lines.length; i++) {
      int c = lines[i].indexOf(':');
      if (c > 0) r.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
    }
    return r;
  }

  private static void writeResponse(OutputStream out, Request req, Response r) throws IOException {
    StringBuilder sb = new StringBuilder();
    sb.append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n");
    sb.append("Content-Type: ").append(r.type).append("\r\n");
    sb.append("Content-Length: ").append(r.body.length).append("\r\n");
    sb.append("Connection: close\r\n");
    for (Map.Entry<String, String> h : r.headers.entrySet()) sb.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
    sb.append("\r\n");
    out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    if (!"HEAD".equals(req.method)) out.write(r.body);
    out.flush();
  }

  private static String reason(int status) {
    switch (status) {
      case 200: return "OK";
      case 302: return "Found";
      case 304: return "Not Modified";
      case 400: return "Bad Request";
      case 403: return "Forbidden";
      case 404: return "Not Found";
      default: return "Error";
    }
  }

  private void readFrames(Ws ws, InputStream in, OutputStream out) throws IOException {
    ByteArrayOutputStream message = new ByteArrayOutputStream();
    int messageOp = -1;
    while (ws.open) {
      int b0;
      try {
        b0 = in.read();
      } catch (SocketTimeoutException e) {
        return; // keine Antwort auf Pings → weg
      }
      if (b0 < 0) return;
      int b1 = readByte(in);
      boolean fin = (b0 & 0x80) != 0;
      int op = b0 & 0x0F;
      boolean masked = (b1 & 0x80) != 0;
      long len = b1 & 0x7F;
      if (len == 126) len = ((long) readByte(in) << 8) | readByte(in);
      else if (len == 127) {
        len = 0;
        for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
      }
      if (len > 1_000_000) return;
      byte[] mask = new byte[4];
      if (masked) readFully(in, mask);
      byte[] payload = new byte[(int) len];
      readFully(in, payload);
      if (masked) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
      switch (op) {
        case 0x0: // Fortsetzung
          if (messageOp < 0) return;
          message.write(payload);
          break;
        case 0x1:
        case 0x2:
          message.reset();
          message.write(payload);
          messageOp = op;
          break;
        case 0x8:
          synchronized (out) {
            writeFrame(out, 0x8, new byte[0]);
            out.flush();
          }
          return;
        case 0x9:
          synchronized (out) {
            writeFrame(out, 0xA, payload);
            out.flush();
          }
          continue;
        default:
          continue; // Pong & Unbekanntes
      }
      if (message.size() > 1_000_000) return;
      if (fin && messageOp >= 0) {
        if (messageOp == 0x1) handler.wsText(ws, new String(message.toByteArray(), StandardCharsets.UTF_8));
        message.reset();
        messageOp = -1;
      }
    }
  }

  private static int readByte(InputStream in) throws IOException {
    int b = in.read();
    if (b < 0) throw new IOException("Ende");
    return b;
  }

  private static void readFully(InputStream in, byte[] buf) throws IOException {
    int off = 0;
    while (off < buf.length) {
      int n = in.read(buf, off, buf.length - off);
      if (n < 0) throw new IOException("Ende");
      off += n;
    }
  }

  static void writeFrame(OutputStream out, int op, byte[] data) throws IOException {
    out.write(0x80 | op);
    if (data.length < 126) {
      out.write(data.length);
    } else if (data.length < 65536) {
      out.write(126);
      out.write((data.length >>> 8) & 0xFF);
      out.write(data.length & 0xFF);
    } else {
      out.write(127);
      long l = data.length;
      for (int i = 7; i >= 0; i--) out.write((int) ((l >>> (8 * i)) & 0xFF));
    }
    out.write(data);
  }
}
