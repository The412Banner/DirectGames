package com.winlator.star.inputcontrols;

/**
 * Door to libbannerin.so, the app side of our Direct controller from Bannerlator
 * (github.com/The412Banner/Bannerlator, app/src/main/cpp/bannerin, GPL-3.0). The library looks its
 * functions up under this class name, so the name stays.
 */
public final class BannerinWriter {
    static { System.loadLibrary("bannerin"); }
    private BannerinWriter() {}

    /** Makes the state file "pad{slot}" in {@code folder}. */
    public static native boolean nativePrepare(String folder, int slot);
    public static native void nativeRelease(int slot);
    public static native boolean nativeOpen(int slot, String folder);
    /** Buttons: A B X Y L1 R1 Select Start L3 R3, bit 12 Guide. D-pad: up 1, right 2, down 4, left 8. */
    public static native boolean nativePublish(int slot, int buttons, float lx, float ly, float rx, float ry, float lt, float rt, int dpad);
    public static native boolean nativeUnplug(int slot);
    public static native boolean nativeSetSlotIdentity(int slot, int bus, int vendor, int product, int version, String key, String name);
    public static native void nativeSetSessionControl(int axisMode, int axisHz, int autoMax, int xinputMode, int xinputFlags);
    public static native void nativeSetFfMode(int mode);
    public static native void nativeSetDInputMode(int mode, int flags);
}
