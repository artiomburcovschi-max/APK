# Правила R8 для release-сборки (isMinifyEnabled = true, isShrinkResources = true).
# Базовые правила Android подключены в build.gradle.kts (proguard-android-optimize.txt), здесь только своё.

# ---------- Мост WebView ----------
# Страница портала вызывает AndroidBridge.onProgress(...), onDetailsReply(...) и другие методы по ИМЕНИ из JavaScript:
# R8 не видит этих вызовов, поэтому без правила методы удалил бы или переименовал, и обновление данных молча сломалось бы.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Сам класс моста (внутренний класс PortalWebEngine) помечен ещё и @Keep: два замка надёжнее одного
-keep class com.agenda.client.PortalWebEngine$WebAppInterface { *; }
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# ---------- Фрагменты ----------
# FragmentManager восстанавливает фрагменты после смерти процесса по имени класса через конструктор без аргументов
-keep public class * extends androidx.fragment.app.Fragment {
    public <init>();
}

# ---------- Читаемые отчёты о сбоях ----------
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# ---------- Предупреждения библиотек про аннотации, которых нет в Android ----------
# jsoup и okhttp ссылаются на классы из аннотаций, они нужны только компилятору
-dontwarn javax.annotation.**
-dontwarn org.jspecify.annotations.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.re2j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
