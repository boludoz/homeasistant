package com.casa.kiosk;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/** Convierte el Firefox embebido en kiosco. GeckoApplication.onCreate llama a init(). */
public final class Kiosk implements Application.ActivityLifecycleCallbacks {
    static final String BASE = "http://192.168.1.89:5050"; // se prueba antes de escanear
    static final String PATH = "/casa";
    static final int SCREEN_SECONDS = 120;
    static final String BROWSER = "org.mozilla.gecko.BrowserApp";

    private static Kiosk self;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Application app;
    private final HandSensor hand;
    private final Runnable sleep = this::darken;
    private Activity current;
    private View curtain;
    private boolean dark, swallowTouch, browserAlive, watching;
    private int taps, failures;
    private long firstTap, lastLoad;

    public static void init(Application app) {
        // GeckoApplication también arranca en procesos auxiliares: ahí no hay pantallas y no molesta.
        if (self == null) app.registerActivityLifecycleCallbacks(self = new Kiosk(app));
    }

    private Kiosk(Application app) {
        this.app = app;
        hand = new HandSensor(app, () -> ui.post(this::wake));
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("kiosk", 0); }

    // ---- Abrir Home Assistant ----

    static void open(Activity from, String base) {
        prefs(from).edit().putString("base", base).commit();
        Intent i = new Intent().setClassName(from, BROWSER);
        self.failures = 0;
        self.lastLoad = SystemClock.elapsedRealtime();
        if (self.browserAlive && loadInCurrentTab(base + PATH)) {
            i.setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else {
            i.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(base + PATH));
        }
        from.startActivity(i);
        self.watch();
    }

    private static boolean loadInCurrentTab(String url) {
        try {
            Class<?> tabs = Class.forName("org.mozilla.gecko.Tabs");
            Object instance = tabs.getMethod("getInstance").invoke(null);
            tabs.getMethod("loadUrl", String.class).invoke(instance, url);
            self.lastLoad = SystemClock.elapsedRealtime();
            return true;
        } catch (Exception e) {
            Log.w("Kiosk", "loadUrl", e);
            return false;
        }
    }

    /** Dirección principal: siempre tiene prioridad. Solo cambia si se escribe otra a mano. */
    static String main(Context c) { return prefs(c).getString("main", BASE); }

    /** Vigila sin parar: vuelve a la dirección principal, recarga páginas con error o busca de nuevo. */
    private void watch() {
        if (watching) return;
        watching = true;
        Thread t = new Thread(() -> {
            while (true) {
                try { Thread.sleep(10000); } catch (InterruptedException e) { return; }
                String main = main(app), base = prefs(app).getString("base", main);
                boolean mainOk = Scanner.reachable(main);
                boolean ok = base.equals(main) ? mainOk : Scanner.reachable(base);
                ui.post(() -> check(base, ok, base.equals(main) ? null : mainOk ? main : null));
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void check(String base, boolean ok, String backTo) {
        if (!isBrowser(current)) { failures = 0; return; }
        if (backTo != null) { open(current, backTo); return; }
        if (!ok) {
            if (++failures >= 2) { failures = 0; search(false); }
            return;
        }
        failures = 0;
        if (SystemClock.elapsedRealtime() - lastLoad > 20000 && !pageOk(base)) loadInCurrentTab(base + PATH);
    }

    /** El servidor responde: ¿la página quedó en error, en otro sitio o trabada cargando? */
    private boolean pageOk(String base) {
        try {
            Class<?> tabs = Class.forName("org.mozilla.gecko.Tabs");
            Object tab = tabs.getMethod("getSelectedTab").invoke(tabs.getMethod("getInstance").invoke(null));
            if (tab == null) return false;
            int state = (Integer) tab.getClass().getMethod("getState").invoke(tab);
            String url = String.valueOf(tab.getClass().getMethod("getURL").invoke(tab));
            if (state == 1) return SystemClock.elapsedRealtime() - lastLoad < 90000; // cargando
            boolean good = state != 3 && url.startsWith(base);
            if (!good) Log.w("Kiosk", "recargo: estado " + state + " en " + url);
            return good;
        } catch (Exception e) {
            Log.w("Kiosk", "pageOk", e);
            return true;
        }
    }

    private void search(boolean forget) {
        if (current != null) current.startActivity(new Intent(current, KioskActivity.class).putExtra("scan", forget));
    }

    // ---- Pantalla en negro y encendido con la mano ----

    private void darken() {
        if (current == null) return;
        dark = true;
        curtain = new View(current);
        curtain.setBackgroundColor(Color.BLACK);
        current.addContentView(curtain, new ViewGroup.LayoutParams(-1, -1));
        brightness(0f);
        hand.start(true);
    }

    private void wake() {
        if (dark) {
            dark = false;
            hand.stop();
            if (curtain != null && curtain.getParent() != null) ((ViewGroup) curtain.getParent()).removeView(curtain);
            curtain = null;
            brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        }
        ui.removeCallbacks(sleep);
        if (current != null) ui.postDelayed(sleep, SCREEN_SECONDS * 1000L);
    }

    private void brightness(float value) {
        if (current == null) return;
        WindowManager.LayoutParams p = current.getWindow().getAttributes();
        p.screenBrightness = value;
        current.getWindow().setAttributes(p);
    }

    // ---- Kiosco ----

    private static boolean isBrowser(Activity a) { return a != null && a.getClass().getName().equals(BROWSER); }

    private void dress(Activity a) {
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        int flags = View.SYSTEM_UI_FLAG_LOW_PROFILE;
        if (Build.VERSION.SDK_INT >= 19) {
            flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        }
        a.getWindow().getDecorView().setSystemUiVisibility(flags);
        hideToolbar(a);
    }

    private static void hideToolbar(Activity a) {
        if (!isBrowser(a)) return;
        View bar = a.findViewById(a.getResources().getIdentifier("browser_chrome", "id", a.getPackageName()));
        if (bar != null && bar.getVisibility() != View.GONE) bar.setVisibility(View.GONE);
    }

    private void intercept(Activity a) {
        Window.Callback real = a.getWindow().getCallback();
        if (real == null || Proxy.isProxyClass(real.getClass())) return;
        a.getWindow().setCallback((Window.Callback) Proxy.newProxyInstance(Kiosk.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("dispatchTouchEvent") && touch((MotionEvent) args[0])) return true;
                    if (name.equals("dispatchKeyEvent") && key(a, (KeyEvent) args[0])) return true;
                    if (name.equals("onWindowFocusChanged") && (Boolean) args[0]) dress(a);
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }));
        if (isBrowser(a)) a.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(() -> hideToolbar(a));
    }

    private boolean touch(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            swallowTouch = dark; // el toque que enciende la pantalla no acciona nada
            wake();
            if (!swallowTouch && current != null) corner(e);
        }
        return swallowTouch;
    }

    private void corner(MotionEvent e) {
        float zone = 72 * app.getResources().getDisplayMetrics().density;
        if (e.getX() >= zone || e.getY() >= zone) { taps = 0; return; }
        if (taps == 0 || e.getEventTime() - firstTap > 3000) { taps = 0; firstTap = e.getEventTime(); }
        if (++taps == 5) { taps = 0; menu(); }
    }

    private boolean key(Activity a, KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_SEARCH) return true;
        if (k != KeyEvent.KEYCODE_BACK) return false;
        // Atrás navega dentro de Home Assistant, pero nunca cierra la app.
        if (e.getAction() == KeyEvent.ACTION_UP && isBrowser(a)) {
            try {
                Class<?> tabs = Class.forName("org.mozilla.gecko.Tabs");
                Object tab = tabs.getMethod("getSelectedTab").invoke(tabs.getMethod("getInstance").invoke(null));
                if (tab != null) tab.getClass().getMethod("doBack").invoke(tab);
            } catch (Exception ex) { Log.w("Kiosk", "doBack", ex); }
        }
        return true;
    }

    private void menu() {
        Activity a = current;
        new AlertDialog.Builder(a).setTitle("Casa").setItems(
                new String[]{"Buscar de nuevo", "Escribir la dirección", "Recargar", "Ajustes de Android"}, (d, which) -> {
                    if (which == 0) search(true);
                    else if (which == 1) a.startActivity(new Intent(a, KioskActivity.class).putExtra("ask", true));
                    else if (which == 2) search(false);
                    else a.startActivity(new Intent(Settings.ACTION_SETTINGS));
                }).show();
    }

    // ---- Ciclo de vida ----

    @Override public void onActivityCreated(Activity a, Bundle b) { if (isBrowser(a)) browserAlive = true; }
    @Override public void onActivityStarted(Activity a) { }
    @Override public void onActivityResumed(Activity a) {
        current = a;
        intercept(a);
        dress(a);
        wake();
    }
    @Override public void onActivityPaused(Activity a) {
        if (current != a) return;
        wake();
        ui.removeCallbacks(sleep);
        current = null;
    }
    @Override public void onActivityStopped(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
    @Override public void onActivityDestroyed(Activity a) { if (isBrowser(a)) browserAlive = false; }
}
