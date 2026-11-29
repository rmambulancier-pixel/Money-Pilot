# SQLCipher : classes appelées par JNI depuis la bibliothèque native.
-keep class net.zetetic.** { *; }
-keepclassmembers class net.zetetic.** { *; }

# Modèles de sauvegarde sérialisés (kotlinx.serialization fournit ses règles,
# on garde en plus nos classes @Serializable par sécurité).
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class app.moneypilot.data.backup.**$$serializer { *; }
-keepclassmembers class app.moneypilot.data.backup.** {
    *** Companion;
}
-keepclasseswithmembers class app.moneypilot.data.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Les noms d'enums sont écrits en base (Room) et dans les sauvegardes : ils ne doivent jamais changer.
-keepclassmembers enum app.moneypilot.domain.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# pdfbox-android (lecture des relevés PDF) : décodeur JPEG 2000 optionnel absent, classes chargées par réflexion conservées.
-dontwarn com.gemalto.jp2.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
