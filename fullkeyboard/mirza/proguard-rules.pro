# Release shrinking for the Mirza full keyboard (R8). Upstream AnySoftKeyboard's rules are included below.
# The app is shrunk but NOT obfuscated: the native dictionary libraries register their Java classes by name in
# JNI_OnLoad (RegisterNatives with hard-coded class paths), and the keyboard's add-ons are read by resource name.
# Same choice as the engine's own proguard-dont-obs.txt.
-dontobfuscate

# Native methods keep their classes (JNI binding, RegisterNatives).
-keepclasseswithmembers class * {
    native <methods>;
}

# Called from native code by name (FindClass / GetMethodID in jnidictionaryv2).
-keep class com.anysoftkeyboard.dictionaries.GetWordsCallback { *; }

# WorkManager and Room create their generated database classes by reflection (no-arg constructor). Without these rules
# R8 removes the constructor and the app crashes at start (NoSuchMethodException: WorkDatabase_Impl.<init>).
-keep class androidx.work.impl.WorkDatabase_Impl { <init>(); }
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# Engine pack: the downloaded speech engine (dictation/.../EnginePack.kt) is loaded on top of the app's classes and
# calls the Kotlin standard library inside this APK. R8 only sees the app's own calls, so without these rules it
# removes what only the pack uses: 1.2.0-alpha10 lost Intrinsics.checkNotNullParameter and «صدای من» and offline
# typing failed with NoSuchMethodError (GlitchTip MIRZA-QALAM-1E). The list is what the 2.0.1 pack names;
# ../scripts/verify-engine-pack-apk.sh checks every release APK against the pack and fails the build on a gap.
-keep class kotlin.jvm.internal.Intrinsics { public static <methods>; }
-keep class kotlin.jvm.internal.DefaultConstructorMarker
-keep class kotlin.jvm.internal.Lambda { <init>(int); }
-keep interface kotlin.jvm.functions.Function1 { *; }
-keep interface kotlin.jvm.functions.Function3 { *; }
-keep class kotlin.Unit { public static final kotlin.Unit INSTANCE; }
-keep class kotlin.collections.ArraysKt** { public static java.lang.String joinToString$default(...); }
-keep class kotlin.text.StringsKt** { public static boolean contains$default(...); }
