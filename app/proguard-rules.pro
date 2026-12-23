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

# IA du téléphone : ML Kit crée son point d'entrée par son nom. Depuis AGP 9, « -keep class X » ne garde plus le constructeur vide,
# et la règle livrée par firebase-components 16.1 ne le demande pas : sans lui, NullPointerException au premier appel (0.20.0 à 0.24.0).
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# pdfbox-android (lecture des relevés PDF) : décodeur JPEG 2000 optionnel absent, classes chargées par réflexion conservées.
-dontwarn com.gemalto.jp2.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
