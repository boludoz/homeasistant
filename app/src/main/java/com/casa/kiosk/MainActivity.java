package com.casa.kiosk;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.net.Inet4Address;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebRequestError;

public class MainActivity extends Activity {
    private static final String PATH = BuildConfig.HA_PATH;
    private static GeckoRuntime runtime;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private GeckoView view;
    private GeckoSession session;
    private TextView status;
    private SharedPreferences prefs;
    private Scanner scanner;
    private Thread worker;
    private boolean canGoBack;
    private int taps;
    private long firstTap;
    private View curtain;
    private HandSensor hand;
    private boolean swallowTouch;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("kiosk", MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        view = new GeckoView(this);
        root.addView(view);
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(22);
        status.setTextColor(Color.WHITE);
        status.setBackgroundColor(Color.BLACK);
        root.addView(status);
        curtain = new View(this);
        curtain.setBackgroundColor(Color.BLACK);
        curtain.setVisibility(View.GONE);
        root.addView(curtain);
        setContentView(root);

        hand = new HandSensor(this, () -> ui.post(this::wake));
        if (Build.VERSION.SDK_INT >= 23 && hand.needsCamera() && !cameraAllowed())
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);

        if (runtime == null) runtime = GeckoRuntime.create(getApplicationContext());
        openSession();
        search();
    }

    private void openSession() {
        session = new GeckoSession();
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onCrash(GeckoSession s) { recover(); }
            @Override public void onKill(GeckoSession s) { recover(); }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onCanGoBack(GeckoSession s, boolean can) { canGoBack = can; }
            @Override public GeckoResult<String> onLoadError(GeckoSession s, String uri, WebRequestError e) {
                if (e.category == WebRequestError.ERROR_CATEGORY_SECURITY) {
                    show("Home Assistant está en " + uri + "\npero su certificado HTTPS no es válido.");
                } else {
                    show("Se perdió la conexión. Buscando de nuevo…");
                    ui.removeCallbacks(retry);
                    ui.postDelayed(retry, 5000);
                }
                return null;
            }
        });
        session.open(runtime);
        view.setSession(session);
    }

    private final Runnable retry = this::search;

    private void recover() {
        ui.post(() -> {
            if (isDestroyed()) return;
            view.releaseSession();
            session.close();
            openSession();
            search();
        });
    }

    private void show(String text) {
        ui.post(() -> { status.setText(text); status.setVisibility(View.VISIBLE); });
    }

    // ---- Búsqueda: última dirección, anuncio mDNS y por último escaneo de puertos ----

    private void search() {
        stopSearch();
        show("Buscando Home Assistant…");
        Scanner s = new Scanner(this::show);
        scanner = s;
        worker = new Thread(() -> {
            try {
                String base = prefs.getString("base", null);
                if (base == null || !Scanner.isHomeAssistant(base)) base = viaMdns();
                if (base == null) {
                    List<String> hosts = Scanner.localHosts();
                    if (!hosts.isEmpty()) base = s.scan(hosts);
                }
                String result = base;
                ui.post(() -> { if (scanner == s) finished(result); });
            } catch (InterruptedException ignored) { }
        });
        worker.start();
    }

    private void stopSearch() {
        ui.removeCallbacks(retry);
        if (scanner != null) scanner.cancel();
        if (worker != null) worker.interrupt();
        scanner = null;
    }

    private void finished(String base) {
        if (base == null) {
            show("No encontré Home Assistant en esta red.\nReintento en 15 segundos…\n\n"
                    + "Para escribir la dirección: 5 toques en la esquina superior izquierda.");
            ui.postDelayed(retry, 15000);
            return;
        }
        prefs.edit().putString("base", base).apply();
        status.setVisibility(View.GONE);
        session.loadUri(base + PATH);
    }

    private String viaMdns() throws InterruptedException {
        NsdManager nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        AtomicReference<String> found = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onServiceFound(NsdServiceInfo info) {
                try {
                    nsd.resolveService(info, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo i, int code) { }
                        @Override public void onServiceResolved(NsdServiceInfo i) {
                            if (!(i.getHost() instanceof Inet4Address)) return;
                            String host = i.getHost().getHostAddress();
                            int port = i.getPort();
                            new Thread(() -> {
                                String base = Scanner.identify(host, port);
                                if (base != null) { found.set(base); done.countDown(); }
                            }).start();
                        }
                    });
                } catch (IllegalArgumentException ignored) { }
            }
            @Override public void onServiceLost(NsdServiceInfo i) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onStartDiscoveryFailed(String t, int c) { done.countDown(); }
            @Override public void onStopDiscoveryFailed(String t, int c) { }
        };
        try {
            nsd.discoverServices("_home-assistant._tcp", NsdManager.PROTOCOL_DNS_SD, listener);
            done.await(5, TimeUnit.SECONDS);
        } catch (RuntimeException ignored) {
        } finally {
            try { nsd.stopServiceDiscovery(listener); } catch (RuntimeException ignored) { }
        }
        return found.get();
    }

    // ---- Pantalla en negro y encendido con la mano ----

    private final Runnable sleep = this::darken;

    private boolean cameraAllowed() {
        return checkPermission(Manifest.permission.CAMERA, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean dark() { return curtain.getVisibility() == View.VISIBLE; }

    private void darken() {
        curtain.setVisibility(View.VISIBLE);
        brightness(0f);
        hand.start(cameraAllowed());
    }

    private void wake() {
        if (dark()) {
            hand.stop();
            curtain.setVisibility(View.GONE);
            brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        }
        ui.removeCallbacks(sleep);
        ui.postDelayed(sleep, BuildConfig.SCREEN_SECONDS * 1000L);
    }

    private void brightness(float value) {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = value;
        getWindow().setAttributes(p);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(sleep);
        hand.stop();
        super.onPause();
    }

    // ---- Kiosco ----

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onResume() {
        super.onResume();
        wake();
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        if (dpm.isDeviceOwnerApp(getPackageName())) {
            dpm.setLockTaskPackages(new ComponentName(this, AdminReceiver.class), new String[]{getPackageName()});
            startLockTask();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (canGoBack) session.goBack();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // El toque que enciende la pantalla no debe accionar nada en Home Assistant.
            swallowTouch = dark();
            wake();
        }
        if (swallowTouch) return true;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float zone = 72 * getResources().getDisplayMetrics().density;
            if (e.getX() < zone && e.getY() < zone) {
                if (taps == 0 || e.getEventTime() - firstTap > 3000) { taps = 0; firstTap = e.getEventTime(); }
                if (++taps == 5) { taps = 0; menu(); }
            } else {
                taps = 0;
            }
        }
        return super.dispatchTouchEvent(e);
    }

    private void menu() {
        String[] items = {"Buscar de nuevo", "Escribir la dirección", "Salir"};
        new AlertDialog.Builder(this).setTitle("Casa").setItems(items, (d, which) -> {
            if (which == 0) {
                prefs.edit().remove("base").apply();
                search();
            } else if (which == 1) {
                askAddress();
            } else {
                try { stopLockTask(); } catch (RuntimeException ignored) { }
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));
            }
        }).show();
    }

    private void askAddress() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(prefs.getString("base", "http://192.168."));
        new AlertDialog.Builder(this).setTitle("Dirección y puerto").setView(input)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Abrir", (d, w) -> {
                    String base = input.getText().toString().trim().replaceAll("/+$", "");
                    if (!base.matches("https?://.+")) base = "http://" + base;
                    stopSearch();
                    finished(base);
                }).show();
    }

    @Override
    protected void onDestroy() {
        stopSearch();
        ui.removeCallbacksAndMessages(null);
        view.releaseSession();
        session.close();
        super.onDestroy();
    }
}
