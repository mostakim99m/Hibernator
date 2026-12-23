# Shizuku starts ShellService by its class name, in another process.
-keep class com.mostakim.hibernator.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Depends on the exact order of its own fields.
-keep class org.lsposed.hiddenapibypass.** { *; }
