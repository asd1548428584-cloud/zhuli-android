# P9：Release 开启 R8 后的必要保留规则。其余由各库 consumer rules 提供。

# SQLCipher / AndroidX SQLite：JNI 回调与数据库工厂按类名加载。
-keep class net.zetetic.** { *; }
-keep class net.sqlcipher.** { *; }
-keep class androidx.sqlite.** { *; }

# Room：生成的实现类由 Room 反射/服务加载，实体字段与 DAO 方法不能被裁剪。
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers class * {
    @androidx.room.* <methods>;
}

# Kotlinx Serialization：本应用主要使用 JsonElement 动态构建，不使用 @Serializable 反射序列化；
# 保留 serializer 管道兼容库内基于反射的查找。
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontwarn kotlinx.serialization.**

# WorkManager 的 Worker 通过类名实例化（含接收器中的 Worker 子类）。
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# 应用内的 Receiver / Activity / Service 由清单实例化；R8 默认保留清单组件，显式声明 Worker 工厂兼容。
-keep class com.zhuli.assistant.work.** { *; }

# 保留行号，便于崩溃归因；不保留源文件路径。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# OkHttp / Conscrypt 可选平台类在 Android 上不存在。
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
