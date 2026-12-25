package com.casa.kiosk;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/** Avisa cuando pasa una mano: proximidad o, si no hay, cámara frontal y sensor de luz. */
@SuppressWarnings("deprecation")
class HandSensor implements SensorEventListener {
    private final Runnable onHand;
    private final SensorManager sensors;
    private final Sensor proximity;
    private Camera camera;
    private SurfaceTexture texture;
    private float light = -1;
    private int[] previous;
    private int frames;

    HandSensor(Context context, Runnable onHand) {
        this.onHand = onHand;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
    }

    boolean needsCamera() { return proximity == null; }

    void start(boolean cameraAllowed) {
        stop();
        if (proximity != null) {
            sensors.registerListener(this, proximity, SensorManager.SENSOR_DELAY_UI);
            return;
        }
        Sensor lux = sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (lux != null) sensors.registerListener(this, lux, SensorManager.SENSOR_DELAY_UI);
        if (cameraAllowed) startCamera();
    }

    void stop() {
        sensors.unregisterListener(this);
        light = -1;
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
            if (v < Math.min(e.sensor.getMaximumRange(), 5f)) onHand.run();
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
