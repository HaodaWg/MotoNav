package com.example.motonav;

/** Map content policy, independent of Android so every style can be tested. */
public final class MapStylePolicy {
    public static final int DRAGON_RADAR = 11;
    public static final int NIGHT_GTA = 12;      // v8.5.5 午夜 GTA：和 GTA5 白天同配色，白天黑夜都不变暗
    private MapStylePolicy() {}
    public static boolean isValid(int theme) { return theme >= 0 && theme <= NIGHT_GTA; }
    public static boolean usesBasemap(int theme) { return theme != DRAGON_RADAR; }
    public static boolean usesAmapCapture(int theme) { return usesBasemap(theme) && theme != 10; }
}
