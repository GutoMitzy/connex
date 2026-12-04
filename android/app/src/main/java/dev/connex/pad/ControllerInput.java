package dev.connex.pad;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.util.Arrays;

/** All callbacks are serialized on Android's main thread. */
final class ControllerInput {
    private final int[] state = new int[7];
    private int deviceId = -1, keys, hat, analogLt, analogRt;
    private boolean digitalLt, digitalRt;
    String descriptor;
    String requiredDescriptor;

    boolean selected(int id) { return deviceId == id; }

    void removed(int id) {
        if (deviceId == id) {
            clearState();
            deviceId = -1;
        }
    }

    void changed(int id) {
        if (deviceId == id) clearState();
    }

    void sendCurrent() { publish(); }

    private boolean select(InputDevice device) {
        if (device == null || device.isVirtual() || (!device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                && !device.supportsSource(InputDevice.SOURCE_JOYSTICK))) return false;
        if (requiredDescriptor != null && deviceId != -1 && !requiredDescriptor.equals(descriptor)) { clearState(); deviceId = -1; }
        if (deviceId >= 0 && InputDevice.getDevice(deviceId) == null) { clearState(); deviceId = -1; }
        if (requiredDescriptor != null && !requiredDescriptor.equals(device.getDescriptor())) return false;
        if (deviceId == -1) {
            deviceId = device.getId();
            descriptor = device.getDescriptor();
            ControllerMotion.selectedId = deviceId;
            ControllerMotion.selectedDescriptor = descriptor;
        }
        return deviceId == device.getId();
    }
    void clearState() {
        keys = hat = analogLt = analogRt = 0;
        digitalLt = digitalRt = false;
        Arrays.fill(state, 0);
        publish();
    }
    private void publish() {
        state[0] = keys | hat;
        state[5] = digitalLt ? 255 : analogLt;
        state[6] = digitalRt ? 255 : analogRt;
        if (SessionService.link != null) SessionService.link.publish(state);
    }

    private int button(int code, boolean swap) {
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: return swap ? 8192 : 4096;
            case KeyEvent.KEYCODE_BUTTON_B: return swap ? 4096 : 8192;
            case KeyEvent.KEYCODE_BUTTON_X: return swap ? 32768 : 16384;
            case KeyEvent.KEYCODE_BUTTON_Y: return swap ? 16384 : 32768;
            case KeyEvent.KEYCODE_BUTTON_L1: return 256;
            case KeyEvent.KEYCODE_BUTTON_R1: return 512;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return 64;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return 128;
            case KeyEvent.KEYCODE_BUTTON_START: return 16;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 32;
            case KeyEvent.KEYCODE_DPAD_UP: return 1;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 2;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 4;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 8;
            default: return 0;
        }
    }

    boolean key(KeyEvent e, boolean swap) {
        int code = e.getKeyCode();
        if ((e.getAction() != KeyEvent.ACTION_DOWN && e.getAction() != KeyEvent.ACTION_UP)) return false;
        int mask = button(code, swap);
        if ((mask == 0 && code != KeyEvent.KEYCODE_BUTTON_L2 && code != KeyEvent.KEYCODE_BUTTON_R2) || !select(e.getDevice())) return false;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BUTTON_L2) digitalLt = down;
        else if (code == KeyEvent.KEYCODE_BUTTON_R2) digitalRt = down;
        else if (down) keys |= mask;
        else keys &= ~mask;
        publish();
        return true;
    }

    private int axis(MotionEvent e, int history, int primary, int fallback, boolean invert, boolean trigger) {
        InputDevice d = e.getDevice();
        InputDevice.MotionRange r = d.getMotionRange(primary, e.getSource());
        if (r == null && fallback >= 0) r = d.getMotionRange(fallback, e.getSource());
        if (r == null) return 0;
        float value = sample(e, history, r.getAxis());
        return trigger ? Mapping.trigger(value, r.getMin(), r.getMax()) : Mapping.stick(value, r.getMin(), r.getMax(), r.getFlat(), invert);
    }

    boolean motion(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_MOVE || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || !select(e.getDevice()))
            return false;
        for (int i = 0; i < e.getHistorySize(); i++) publishMotion(e, i);
        publishMotion(e, -1);
        return true;
    }

    private static float sample(MotionEvent e, int history, int axis) {
        return history < 0 ? e.getAxisValue(axis) : e.getHistoricalAxisValue(axis, history);
    }

    private void publishMotion(MotionEvent e, int history) {
        state[1] = axis(e, history, MotionEvent.AXIS_X, -1, false, false);
        state[2] = axis(e, history, MotionEvent.AXIS_Y, -1, true, false);
        state[3] = axis(e, history, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX, false, false);
        state[4] = axis(e, history, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY, true, false);
        analogLt = axis(e, history, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, false, true);
        analogRt = axis(e, history, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, false, true);
        hat = Mapping.hat(sample(e, history, MotionEvent.AXIS_HAT_X), sample(e, history, MotionEvent.AXIS_HAT_Y));
        publish();
    }
}