# The app has no libraries and uses no reflection; Android's defaults keep what the manifest names.
# Log text goes only to the app's own redacted file (MdmLog), never to the system log.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
