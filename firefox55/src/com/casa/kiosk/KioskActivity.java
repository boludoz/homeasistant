package com.casa.kiosk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.TextView;
import java.util.List;

/** Pantalla de inicio: busca Home Assistant y abre el navegador embebido. */
public class KioskActivity extends Activity {
    private final Handler ui = new Handler();
    private final Runnable retry = this::search;
    private TextView status;
    private volatile Scanner scanner;
    private boolean asking;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(22);
        status.setTextColor(Color.WHITE);
        status.setBackgroundColor(Color.BLACK);
        setContentView(status);
    }

    @Override protected void onNewIntent(Intent intent) { setIntent(intent); }

    @Override protected void onResume() {
        super.onResume();
        if (getIntent().getBooleanExtra("ask", false)) {
            getIntent().removeExtra("ask");
            ask();
        } else if (!asking) {
            search();
        }
    }

    @Override protected void onPause() {
        super.onPause();
        cancel();
    }

    private void cancel() {
        ui.removeCallbacks(retry);
        if (scanner != null) scanner.cancel();
        scanner = null;
    }

    private void search() {
        cancel();
        Scanner s = scanner = new Scanner(t -> ui.post(() -> status.setText(t)));
        boolean scan = getIntent().getBooleanExtra("scan", false);
        getIntent().removeExtra("scan");
        String main = Kiosk.main(this);
        if (!scan) status.setText("Conectando con " + main + Kiosk.PATH + "…");
        new Thread(() -> {
            try {
                String base = scan ? null : known(s, main);
                if (base == null) {
                    // Mientras escanea sigue probando la dirección principal
                    if (!scan) new Thread(() -> {
                        while (scanner == s) {
                            if (Scanner.reachable(main)) { done(s, main); return; }
                            SystemClock.sleep(3000);
                        }
                    }).start();
                    List<String> hosts = Scanner.localHosts();
                    if (!hosts.isEmpty()) base = s.scan(hosts);
                }
                done(s, base);
            } catch (InterruptedException ignored) { }
        }).start();
    }

    /** Cinco intentos con la principal (el WiFi puede tardar en conectar) y luego la última que funcionó. */
    private String known(Scanner s, String main) {
        for (int i = 0; i < 5 && scanner == s; i++) {
            if (Scanner.reachable(main)) return main;
            SystemClock.sleep(2000);
        }
        String last = Kiosk.prefs(this).getString("base", main);
        return !last.equals(main) && Scanner.reachable(last) ? last : null;
    }

    private void done(Scanner s, String base) {
        ui.post(() -> { if (scanner == s) { cancel(); finished(base); } });
    }

    private void finished(String base) {
        if (base != null) { status.setText("Abriendo " + base + Kiosk.PATH); Kiosk.open(this, base); return; }
        status.setText("No encontré Home Assistant en esta red.\nReintento en 5 segundos…\n\n"
                + "Para escribir la dirección: 5 toques en la esquina superior izquierda.");
        ui.postDelayed(retry, 5000);
    }

    private void ask() {
        asking = true;
        cancel();
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(Kiosk.prefs(this).getString("main", Kiosk.BASE));
        new AlertDialog.Builder(this).setTitle("Dirección y puerto").setView(input).setCancelable(false)
                .setNegativeButton("Cancelar", (d, w) -> { asking = false; search(); })
                .setPositiveButton("Abrir", (d, w) -> {
                    asking = false;
                    String typed = Scanner.cleanBase(input.getText().toString());
                    Kiosk.prefs(this).edit().putString("main", typed).commit();
                    search();
                }).show();
    }
}
