-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class de.pierelucas.openjobnet.api.** { *; }
-keep,includedescriptorclasses class de.pierelucas.openjobnet.api.**$$serializer { *; }

# Kotlin serialization models stored on disk
-keepclassmembers class de.pierelucas.openjobnet.local.** { *; }
-keep,includedescriptorclasses class de.pierelucas.openjobnet.local.**$$serializer { *; }

# JavaMail (android-mail)
-keep class javax.mail.** { *; }
-keep class com.sun.mail.** { *; }
-keep class javax.activation.** { *; }
-dontwarn javax.mail.**
-dontwarn com.sun.mail.**
-dontwarn javax.activation.**

# Tink (via security-crypto) references errorprone annotations that are compile-only.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi

# PDFBox only merges PDFs and embeds JPEGs. Android PdfRenderer displays the result.
# The optional JPEG 2000 codec is not used by either path.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
