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
