-keep class com.directgames.play.Screen { *; }
-keep class com.github.luben.zstd.** { *; }
-dontobfuscate
-keep class com.winlator.star.inputcontrols.BannerinWriter { *; }
# Called by name from Rust and from a page.
-keep class com.directgames.stores.Engine { *; }
-keep class com.directgames.stores.Engine$Door { *; }
