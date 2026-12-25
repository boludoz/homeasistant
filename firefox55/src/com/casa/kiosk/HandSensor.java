package com.casa.kiosk;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

/**
 * Avisa cuando se mueve la tablet (giroscopio o acelerómetro) o pasa una mano (proximidad o, si no hay,
 * cámara frontal y luz). Solo funciona con la pantalla en negro y en su propio hilo, para no frenar el panel.
 */
@SuppressWarnings("deprecation")
class HandSensor implements SensorEventListener {
    private final Runnable onHand;
    private final SensorManager sensors;
    private final Sensor proximity;
    private final Handler thread;
    private final float[] rest = new float[3];
    private boolean resting;
    private float distance = -1;
    private Camera camera;
    private SurfaceTexture texture;
    private float light = -1;
    private int[] previous;
    private int frames;

    HandSensor(Context context, Runnable onHand) {
        this.onHand = onHand;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        HandlerThread t = new HandlerThread("CasaSensores", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        thread = new Handler(t.getLooper());
    }

    void start(boolean cameraAllowed) { thread.post(() -> begin(cameraAllowed)); }

    void stop() { thread.post(this::end); }

    private void listen(Sensor s) {
        if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_UI, thread);
    }

    private void begin(boolean cameraAllowed) {
        end();
        listen(sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE));
        listen(sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER));
        if (proximity != null) {
            listen(proximity);
            return;
        }
        listen(sensors.getDefaultSensor(Sensor.TYPE_LIGHT));
        if (cameraAllowed) startCamera();
    }

    private void end() {
        sensors.unregisterListener(this);
        light = -1;
        distance = -1;
        resting = false;
        previous = null;
        frames = 0;
        if (camera != null) {
            camera.setPreviewCallback(null);
            camera.release();
            camera = null;
        }
        if (texture != null) { texture.release(); texture = null; }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float v = e.values[0];
        if (e.sensor.getType() == Sensor.TYPE_PROXIMITY) {
            // Solo al acercarse: un sensor tapado o trabado en "cerca" no debe dejarla siempre encendida.
            float near = Math.min(e.sensor.getMaximumRange(), 5f);
            if (v < near && distance >= near) onHand.run();
            distance = v;
            return;
        }
        if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            if (Math.abs(v) + Math.abs(e.values[1]) + Math.abs(e.values[2]) > 0.35f) onHand.run();
            return;
        }
        if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float change = 0;
            for (int i = 0; i < 3; i++) {
                if (resting) change += Math.abs(e.values[i] - rest[i]);
                rest[i] = resting ? rest[i] * 0.8f + e.values[i] * 0.2f : e.values[i];
            }
            resting = true;
            if (change > 1.2f) onHand.run();
            return;
        }
        // La sombra de la mano baja la luz de golpe; el promedio sigue los cambios lentos.
        if (light > 5 && v < light * 0.6f) onHand.run();
        light = light < 0 ? v : light * 0.9f + v * 0.1f;
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    private void startCamera() {
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras() && camera == null; i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) camera = Camera.open(i);
            }
            if (camera == null) return;
            Camera.Parameters p = camera.getParameters();
            Camera.Size small = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (s.width >= 160 && (small == null || s.width * s.height < small.width * small.height)) small = s;
            }
            if (small != null) p.setPreviewSize(small.width, small.height);
            p.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(p);
            Camera.Size size = camera.getParameters().getPreviewSize();
            texture = new SurfaceTexture(0);
            camera.setPreviewTexture(texture);
            // Las imágenes solo se comparan en memoria: no se guardan ni se envían.
            camera.setPreviewCallback((data, c) -> frame(data, size.width, size.height));
            camera.startPreview();
        } catch (Exception e) {
            if (camera != null) { camera.release(); camera = null; }
        }
    }

    private void frame(byte[] data, int w, int h) {
        if (++frames % 4 != 0) return;
        int[] now = Motion.grid(data, w, h);
        // Los primeros cuadros se ignoran mientras se ajusta la exposición.
        if (previous != null && frames > 45 && Motion.moved(previous, now)) onHand.run();
        previous = now;
    }
}
