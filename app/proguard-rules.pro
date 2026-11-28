# ---- TDLib (org.drinkless.tdlib) ----
# The generated TdApi classes are instantiated and populated purely by reflection
# from TelegramSession/Td, so their names and public fields must survive shrinking.
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# ---- App reflection targets ----
# Td.setIfPresent()/get() look up fields by name on TdApi classes built at runtime.
-keepclassmembers class com.aprax.teledrive.data.telegram.** { *; }

# Room generated implementations are referenced reflectively.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# Kotlin coroutines / metadata noise.
-dontwarn kotlinx.coroutines.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
