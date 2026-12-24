# Biar stack trace crash tetap kebaca jelas (nama file & nomor baris)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Jaga anotasi & enum (aman buat .values() / .valueOf() di SharedPreferences)
-keepattributes *Annotation*
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
