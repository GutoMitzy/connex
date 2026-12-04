package dev.connex.pad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.hardware.input.InputManager;
import android.os.Build;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;

public final class GamepadAccess extends AccessibilityService implements InputManager.InputDeviceListener {
    private static GamepadAccess service;
    static String target;
    private final ControllerInput input = new ControllerInput();
    private boolean active;
    private int downs, ups, motions;
    private boolean disconnected;

    static boolean armed() { return service != null && service.active; }

    static String status() {
        if (service.disconnected) return "Controle desconectado. Aguardando reconexão.";
        return "Teste em segundo plano · pressionar/soltar: " + service.downs + "/" + service.ups
                + " · movimentos: " + service.motions;
    }

    static void sync() {
        if (service != null) service.configure(Build.VERSION.SDK_INT >= 34 && SessionService.link != null
                && !SessionService.focused && target != null);
    }

    private void configure(boolean enable) {
        if (active == enable || Build.VERSION.SDK_INT < 34) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        if (enable) info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        else info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        info.setMotionEventSources(enable ? InputDevice.SOURCE_JOYSTICK : 0);
        setServiceInfo(info);
        input.clearState();
        input.requiredDescriptor = target;
        active = enable;
        downs = ups = motions = 0;
        disconnected = false;
    }

    @Override protected void onServiceConnected() {
        service = this;
        getSystemService(InputManager.class).registerInputDeviceListener(this, null);
        sync();
    }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (!active || !(e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_DPAD)
                || e.isFromSource(InputDevice.SOURCE_JOYSTICK))) return false;
        if (!input.key(e, getSharedPreferences("pairing", MODE_PRIVATE).getBoolean("swap", false))) return false;
        disconnected = false;
        if (e.getAction() == KeyEvent.ACTION_UP) ups++;
        else if (e.getRepeatCount() == 0) downs++;
        return true;
    }

    @Override public void onMotionEvent(MotionEvent e) {
        if (active && input.motion(e)) {
            motions++;
            disconnected = false;
        }
    }

    @Override public void onInputDeviceAdded(int id) {}
    @Override public void onInputDeviceChanged(int id) { if (active) input.changed(id); }
    @Override public void onInputDeviceRemoved(int id) {
        if (active && input.selected(id)) {
            input.removed(id);
            disconnected = true;
        }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { if (active) input.clearState(); }
    @Override public void onDestroy() {
        if (active) input.clearState();
        active = false;
        service = null;
        getSystemService(InputManager.class).unregisterInputDeviceListener(this);
        super.onDestroy();
    }
}
