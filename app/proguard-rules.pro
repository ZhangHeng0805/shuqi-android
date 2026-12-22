# 送气助手混淆规则
#
# 只影响 release（debug 不混淆，方便联调和看堆栈）。
# 数据库和备份都用字符串列名 / 字符串 key 手工读写，没有反射，所以不需要为大范围保留字段。

# 高德地图 / 搜索 SDK：内部大量反射和 JNI 回调，必须整体保留
-keep class com.amap.api.** { *; }
-keep class com.autonavi.** { *; }
-keep class com.loc.** { *; }
-dontwarn com.amap.api.**
-dontwarn com.autonavi.**

# Compose / Kotlin 协程由官方 consumer 规则覆盖，这里不再重复

# 保留行号，崩溃堆栈还能看
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
