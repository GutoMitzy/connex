package dev.connex.pad;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.view.InputDevice;
import java.util.Arrays;

/** Reads only the selected input device's sensors. Call on the main thread. */
final class ControllerMotion implements SensorEventListener {
    static int selectedId = -1;
    static String selectedDescriptor;
    private int attached = -1;
    private SensorManager manager;
    private Sensor gyro, accel;
    private final float[] sample = new float[6];
    String status = "aguardando controle";

    void refresh() {
        if (Build.VERSION.SDK_INT < 31) { status = "requer Android 12"; return; }
        if (selectedId == -1) {
            InputDevice candidate = null;
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice pad = InputDevice.getDevice(id);
                if (pad == null || pad.isVirtual() || !(pad.supportsSource(InputDevice.SOURCE_GAMEPAD)
                        || pad.supportsSource(InputDevice.SOURCE_JOYSTICK))) continue;
                if (candidate != null) { candidate = null; break; }
                candidate = pad;
            }
            if (candidate != null) {
                selectedId = candidate.getId();
                selectedDescriptor = candidate.getDescriptor();
            }
        }
        InputDevice device = InputDevice.getDevice(selectedId);
        if (device == null || !device.getDescriptor().equals(selectedDescriptor)) {
            close();
            status = "aguardando controle";
            return;
        }
        if (attached == device.getId()) return;
        close();
        attached = device.getId();
        manager = device.getSensorManager();
        accel = register(Sensor.TYPE_ACCELEROMETER);
        gyro = register(Sensor.TYPE_GYROSCOPE);
        status = gyro == null && accel == null ? "sem sensor exposto" : "aguardando amostra";
    }

    private Sensor register(int type) {
        Sensor sensor = manager.getDefaultSensor(type);
        return sensor != null && manager.registerListener(this, sensor, 10000) ? sensor : null;
    }

    void close() {
        if (manager != null) manager.unregisterListener(this);
        manager = null;
        gyro = accel = null;
        attached = -1;
        Arrays.fill(sample, 0f);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (SessionService.link == null || attached != selectedId || event.values.length < 3) return;
        boolean angular = event.sensor.getType() == Sensor.TYPE_GYROSCOPE;
        if (!angular && event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        System.arraycopy(event.values, 0, sample, angular ? 3 : 0, 3);
        {
            SessionService.link.motion(event.timestamp / 1000, sample);
            status = gyro == null ? "acelerômetro" : accel == null ? "giroscópio" : "giroscópio e aceleração";
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
