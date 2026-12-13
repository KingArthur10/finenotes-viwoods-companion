package android.os.enote;

/** Compile-time stub of Viwoods' framework interface; never packaged. */
public interface ENoteWritingInputListener {
    /**
     * One pen sample, straight from the kernel. Argument names from
     * libpaintworker's log line: x, y, pressedValue, tilt, toolType,
     * action, actionButton, buttonState.
     */
    void onInput(int x, int y, int pressedValue, float tilt, int toolType, int action, int actionButton, int buttonState);
}
