# kotlinx.serialization kendi kurallarını getirir; ek kural gerekmiyor.

# ML Kit kayıt sınıflarını yansımayla kurar; kendi kuralı kurucuyu saymadığı için R8 onu siliyor ve çeviri açılınca klavye çöküyordu.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }
