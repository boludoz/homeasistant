package com.casa.kiosk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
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
    private Scanner scanner;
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
        status.setText("Buscando Home Assistant…");
        Scanner s = scanner = new Scanner(t -> ui.post(() -> status.setText(t)));
        boolean scan = getIntent().getBooleanExtra("scan", false);
        getIntent().removeExtra("scan");
        new Thread(() -> {
            String base = Kiosk.prefs(this).getString("base", Kiosk.BASE);
            try {
                if (!scan && !Scanner.reachable(base) && Scanner.reachable(Kiosk.BASE)) base = Kiosk.BASE;
                if (scan || !Scanner.reachable(base)) {
                    List<String> hosts = Scanner.localHosts();
                    base = hosts.isEmpty() ? null : s.scan(hosts);
                }
            } catch (InterruptedException e) { return; }
            String result = base;
            ui.post(() -> { if (scanner == s) finished(result); });
        }).start();
    }

    private void finished(String base) {
        scanner = null;
        if (base != null) { status.setText("Abriendo " + base + Kiosk.PATH); Kiosk.open(this, base); return; }
        status.setText("No encontré Home Assistant en esta red.\nReintento en 15 segundos…\n\n"
                + "Para escribir la dirección: 5 toques en la esquina superior izquierda.");
        ui.postDelayed(retry, 15000);
    }

    private void ask() {
        asking = true;
        cancel();
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(Kiosk.prefs(this).getString("base", Kiosk.BASE));
        new AlertDialog.Builder(this).setTitle("Dirección y puerto").setView(input).setCancelable(false)
                .setNegativeButton("Cancelar", (d, w) -> { asking = false; search(); })
                .setPositiveButton("Abrir", (d, w) -> {
                    asking = false;
                    String base = input.getText().toString().trim().replaceAll("/+$", "");
                    if (!base.matches("https?://.+")) base = "http://" + base;
                    Kiosk.open(this, base);
                }).show();
    }
}
