package de.partyboerse.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import de.partyboerse.core.Hub;

/**
 * Gastgeber-Ansicht: startet den Server-Dienst und zeigt die Gastgeber-Seite in einer WebView.
 */
public class MainActivity extends Activity {
  private WebView web;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private boolean loaded;
  private int tries;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow().setStatusBarColor(Color.parseColor("#040A32"));
    getWindow().setNavigationBarColor(Color.parseColor("#030828"));

    web = new WebView(this);
    web.setBackgroundColor(Color.parseColor("#030A3D"));
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setUseWideViewPort(true);
    s.setLoadWithOverviewMode(true);
    s.setCacheMode(WebSettings.LOAD_NO_CACHE);
    web.addJavascriptInterface(new Bridge(), "Android");
    web.setWebChromeClient(new WebChromeClient());
    web.setWebViewClient(new WebViewClient() {
      @Override
      public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        Uri u = request.getUrl();
        String host = u.getHost();
        if ("127.0.0.1".equals(host) || "localhost".equals(host)) return false;
        openExternal(u.toString());
        return true;
      }

      @Override
      public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
        if (request.isForMainFrame()) {
          loaded = false;
          handler.postDelayed(MainActivity.this::loadWhenReady, 800);
        }
      }
    });
    setContentView(web);
    web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 7);
    }
    startService();
    loadWhenReady();
  }

  private void startService() {
    Intent i = new Intent(this, PartyService.class);
    startForegroundService(i);
  }

  private void loadWhenReady() {
    if (loaded) return;
    Hub h = PartyService.hub;
    if (h == null) {
      if (PartyService.startError != null) {
        Toast.makeText(this, PartyService.startError, Toast.LENGTH_LONG).show();
        return;
      }
      if (++tries > 200) {
        Toast.makeText(this, "Server startet nicht – App bitte neu öffnen", Toast.LENGTH_LONG).show();
        return;
      }
      handler.postDelayed(this::loadWhenReady, 150);
      return;
    }
    loaded = true;
    web.loadUrl("http://127.0.0.1:" + Hub.PORT + "/host?key=" + h.hostKey());
  }

  private void openExternal(String url) {
    try {
      startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (Exception e) {
      Toast.makeText(this, "Kein Browser gefunden", Toast.LENGTH_SHORT).show();
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (PartyService.hub == null) {
      loaded = false;
      startService();
      loadWhenReady();
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    // Party wurde über die Benachrichtigung beendet → beim Öffnen neu starten
    if (PartyService.hub == null && loaded) {
      loaded = false;
      tries = 0;
      startService();
      loadWhenReady();
    }
  }

  @Override
  public void onBackPressed() {
    if (web.canGoBack()) {
      web.goBack();
      return;
    }
    // Server läuft weiter – nur in den Hintergrund
    moveTaskToBack(true);
    Toast.makeText(this, "Partybörse läuft weiter. Beenden über die Benachrichtigung.", Toast.LENGTH_LONG).show();
  }

  @Override
  protected void onDestroy() {
    web.destroy();
    super.onDestroy();
  }

  /** Für die Webseite: window.Android.openExternal(url) */
  public class Bridge {
    @JavascriptInterface
    public void openExternal(String url) {
      handler.post(() -> MainActivity.this.openExternal(url));
    }
  }
}
