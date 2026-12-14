-keep class org.opencv.** { *; }
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-dontwarn com.tom_roush.**
-dontwarn org.opencv.**
# If R8 still reports "Missing class", paste the generated rules from
# app/build/outputs/mapping/release/missing_rules.txt here.
