package com.casa.kiosk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.*;

/** Busca Home Assistant en la red local. Java puro, sin dependencias de Android. */
public class Scanner {
    public interface Progress { void update(String text); }

    private static final int THREADS = 128;
    private static final int[] COMMON = {8123, 80, 443, 8124, 8080, 8443, 8000, 8081, 8088, 8888, 5000, 3000, 9000};

    private final Progress progress;
    private volatile boolean cancelled;

    public Scanner(Progress progress) { this.progress = progress; }

    public void cancel() { cancelled = true; }

    /** Devuelve la base, p. ej. http://192.168.1.20:8123, o null. */
    public String scan(List<String> hosts) throws InterruptedException {
        Set<String> alive = Collections.newSetFromMap(new ConcurrentHashMap<>());
        progress.update("Buscando en los puertos habituales…");
        List<int[]> jobs = new ArrayList<>();
        for (int port : COMMON) for (int h = 0; h < hosts.size(); h++) jobs.add(new int[]{h, port});
        String found = run(hosts, jobs.size(), jobs::get, 500, alive, null);
        if (found != null || cancelled) return found;

        List<String> up = new ArrayList<>(alive);
        for (int i = 0; i < up.size() && !cancelled; i++) {
            String host = up.get(i);
            String label = "Revisando todos los puertos de " + host + " (" + (i + 1) + "/" + up.size() + ")";
            progress.update(label);
            found = run(Collections.singletonList(host), 65535, n -> new int[]{0, n + 1}, 400, alive, label);
            if (found != null) return found;
        }
        return null;
    }

    private interface Jobs { int[] get(int n); }

    private String run(List<String> hosts, int total, Jobs jobs, int timeout, Set<String> alive, String label)
            throws InterruptedException {
        AtomicInteger next = new AtomicInteger();
        AtomicReference<String> found = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        for (int t = 0; t < THREADS; t++) pool.execute(() -> {
            int n;
            while (!cancelled && found.get() == null && (n = next.getAndIncrement()) < total) {
                int[] job = jobs.get(n);
                String host = hosts.get(job[0]);
                if (label != null && n % 4096 == 0) progress.update(label + " " + n * 100L / total + "%");
                if (skip(job[1]) || !open(host, job[1], timeout, alive)) continue;
                String url = identify(host, job[1]);
                if (url != null) found.compareAndSet(null, url);
            }
        });
        pool.shutdown();
        try {
            pool.awaitTermination(1, TimeUnit.HOURS);
        } catch (InterruptedException e) {
            cancelled = true;
            throw e;
        }
        return found.get();
    }

    /** Puertos de impresora: enviarles una petición HTTP puede imprimir hojas. */
    private static boolean skip(int port) { return port == 515 || (port >= 9100 && port <= 9109); }

    private static boolean open(String host, int port, int timeout, Set<String> alive) {
        try (Socket s = new Socket(Proxy.NO_PROXY)) {
            s.connect(new InetSocketAddress(host, port), timeout);
            alive.add(host);
            return true;
        } catch (ConnectException e) {
            // "Connection refused" significa que el equipo existe aunque el puerto esté cerrado.
            if (String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).contains("refused")) alive.add(host);
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    public static String identify(String host, int port) {
        String[] schemes = port == 443 || port == 8443
                ? new String[]{"https", "http"} : new String[]{"http", "https"};
        for (String scheme : schemes) {
            String base = scheme + "://" + host + ":" + port;
            if (isHomeAssistant(base)) return base;
        }
        return null;
    }

    public static boolean isHomeAssistant(String base) {
        return get(base + "/manifest.json").contains("Home Assistant")
                || get(base + "/").contains("<title>Home Assistant</title>");
    }

    private static String get(String address) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(address).openConnection(Proxy.NO_PROXY);
            if (c instanceof HttpsURLConnection) relax((HttpsURLConnection) c);
            c.setConnectTimeout(1500);
            c.setReadTimeout(2500);
            c.setInstanceFollowRedirects(false);
            if (c.getResponseCode() != 200) return "";
            long deadline = System.nanoTime() + 4_000_000_000L;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (InputStream in = c.getInputStream()) {
                int n;
                while (out.size() < 65536 && System.nanoTime() < deadline && (n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Solo para reconocer el servidor (no se envía ningún dato); el navegador sí valida certificados. */
    private static void relax(HttpsURLConnection c) throws Exception {
        TrustManager[] all = {new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] a, String b) { }
            public void checkServerTrusted(X509Certificate[] a, String b) { }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, all, null);
        c.setSSLSocketFactory(ctx.getSocketFactory());
        c.setHostnameVerifier((h, s) -> true);
    }

    /** Todas las direcciones de las redes privadas a las que está conectada la tablet. */
    public static List<String> localHosts() {
        Set<String> hosts = new LinkedHashSet<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InterfaceAddress ia : nic.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address) || !ia.getAddress().isSiteLocalAddress()) continue;
                    hosts.addAll(range(ia.getAddress().getAddress(), ia.getNetworkPrefixLength()));
                }
            }
        } catch (SocketException ignored) { }
        return new ArrayList<>(hosts);
    }

    static List<String> range(byte[] ip, int prefix) {
        if (prefix < 22 || prefix > 30) prefix = 24;
        int addr = (ip[0] & 255) << 24 | (ip[1] & 255) << 16 | (ip[2] & 255) << 8 | (ip[3] & 255);
        int size = 1 << (32 - prefix);
        int net = addr & -size;
        List<String> out = new ArrayList<>();
        for (int i = 1; i < size - 1; i++) {
            int a = net + i;
            out.add((a >>> 24) + "." + (a >>> 16 & 255) + "." + (a >>> 8 & 255) + "." + (a & 255));
        }
        return out;
    }
}
