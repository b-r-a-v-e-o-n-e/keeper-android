# gomobile bindings (embedded Yggdrasil) are called through JNI by name
-keep class go.** { *; }
-keep class yggmobile.** { *; }
# tor-android / jtorctl
-keep class org.torproject.jni.** { *; }
-keep class net.freehaven.tor.control.** { *; }
-dontwarn org.slf4j.**
