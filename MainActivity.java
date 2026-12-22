package uz.shahar.haydovchisi;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import com.getcapacitor.BridgeActivity;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public class MainActivity extends BridgeActivity {
    private static final int PORT = 8765;
    private volatile ServerSocket server;
    private volatile int session = 0;
    private final Map<Integer, Socket> peers = new ConcurrentHashMap<>();
    private final ExecutorService out = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        getBridge().getWebView().addJavascriptInterface(new Lan(), "LanBridge");
        android.webkit.WebSettings ws = getBridge().getWebView().getSettings();
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setTextZoom(100);
        getBridge().getWebView().reload();
    }

    private void emit(int sess, String type, int id, String data) {
        if (sess != session) return;
        String js = "window.onLan&&window.onLan(" + JSONObject.quote(type) + "," + id + "," + JSONObject.quote(data) + ")";
        runOnUiThread(() -> getBridge().getWebView().evaluateJavascript(js, null));
    }

    private void read(int sess, int id, Socket s, boolean isHost) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = in.readLine()) != null) emit(sess, "msg", id, line);
        } catch (IOException ignored) { }
        peers.remove(id);
        emit(sess, isHost ? "left" : "closed", id, "");
    }

    private void closeAll() {
        session++;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        server = null;
        for (Socket s : peers.values()) try { s.close(); } catch (IOException ignored) { }
        peers.clear();
    }

    class Lan {
        @JavascriptInterface
        public boolean host() {
            closeAll();
            final int sess = session;
            try {
                server = new ServerSocket(PORT);
            } catch (IOException e) {
                return false;
            }
            final ServerSocket ss = server;
            new Thread(() -> {
                int next = 1;
                try {
                    while (sess == session) {
                        Socket s = ss.accept();
                        s.setTcpNoDelay(true);
                        final int id = next++;
                        peers.put(id, s);
                        new Thread(() -> read(sess, id, s, true)).start();
                    }
                } catch (IOException ignored) { }
            }).start();
            return true;
        }

        @JavascriptInterface
        public void join(String ip) {
            closeAll();
            final int sess = session;
            new Thread(() -> {
                try {
                    Socket s = new Socket();
                    s.connect(new InetSocketAddress(ip, PORT), 5000);
                    s.setTcpNoDelay(true);
                    peers.put(0, s);
                    emit(sess, "open", 0, "");
                    read(sess, 0, s, false);
                } catch (IOException e) {
                    emit(sess, "error", 0, "");
                }
            }).start();
        }

        @JavascriptInterface
        public void send(int id, String line) {
            out.execute(() -> {
                Socket s = peers.get(id);
                if (s == null) return;
                try {
                    s.getOutputStream().write((line + "\n").getBytes("UTF-8"));
                } catch (IOException ignored) { }
            });
        }

        @JavascriptInterface
        public void close() { closeAll(); }

        @JavascriptInterface
        public String ip() {
            try {
                for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                    for (InetAddress a : Collections.list(n.getInetAddresses()))
                        if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
            } catch (SocketException ignored) { }
            return "192.168.43.1";
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        getWindow().getDecorView().setSystemUiVisibility(
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    public void onResume() {
        super.onResume();
        Intent i = getIntent();
        Uri uri = i == null ? null : i.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        i.setData(null);
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            byte[] buf = new byte[262144];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            String js = "(function t(s){if(window.__addMod)window.__addMod(s);else setTimeout(function(){t(s)},500)})("
                    + JSONObject.quote(new String(buf, 0, n, "UTF-8")) + ")";
            getBridge().getWebView().postDelayed(() -> getBridge().getWebView().evaluateJavascript(js, null), 1500);
        } catch (Exception e) {
            android.util.Log.e("uzbmod", "ochilmadi", e);
        }
    }
}
