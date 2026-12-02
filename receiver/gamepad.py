class Xbox:
    def __init__(self, device=None):
        if device is None:
            import vgamepad as vg
            device = vg.VX360Gamepad()
        self.device = device

    def __call__(self, state):
        buttons, lx, ly, rx, ry, lt, rt = state
        self.device.reset()
        self.device.press_button(button=buttons)
        self.device.left_joystick(x_value=lx, y_value=ly)
        self.device.right_joystick(x_value=rx, y_value=ry)
        self.device.left_trigger(value=lt)
        self.device.right_trigger(value=rt)
        self.device.update()
