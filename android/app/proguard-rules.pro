# Les bibliothèques (WorkManager, Compose, Coil, osmdroid) apportent leurs propres règles.
# La journalisation de l'appli écrit le nom des erreurs : on le garde, avec les lignes des traces.
-keepnames class * extends java.lang.Throwable
-keepattributes SourceFile,LineNumberTable
