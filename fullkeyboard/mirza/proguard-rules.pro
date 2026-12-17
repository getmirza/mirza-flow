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

# The offline engine pack (EnginePack: engine.jar, loaded at run time with this app's class loader as parent) calls
# the Kotlin standard library by name. R8 cannot see those calls and removed them: «صدای من» failed with
# "No static method checkNotNullParameter" (owner's phone, 15 Dec 2026), and offline dictation would too.
# The pack 2.0.1 calls exactly these; scripts check every reference of the pack against the APK before a release.
-keep class kotlin.jvm.internal.Intrinsics { *; }
-keep class kotlin.jvm.internal.Lambda { *; }
-keep interface kotlin.jvm.functions.** { *; }
-keep class kotlin.collections.ArraysKt* { *; }
-keep class kotlin.text.StringsKt* { *; }

# Store release gate (scripts/verify-store-apk.sh) reads these from the finished APK, so R8 keeps them as written:
# BuildConfig values, the store billing libraries, the OfflineModels labels, and the Myket purchase filter (inlined, it
# put the restore-only CoinPacks list inside the Myket purchase screen and failed the "sells no CoinPacks" check).
-keep class app.getmirza.keyboard.BuildConfig { *; }
-keep class ir.myket.billingclient.** { *; }
-keep class ir.cafebazaar.poolakey.** { *; }
-keepclassmembers class app.getmirza.qalam.OfflineModels { *; }
-keep class app.getmirza.keyboard.MyketPurchaseDecisionKt { *; }
-keep class app.getmirza.keyboard.StorePurchaseFlowKt { *; }
