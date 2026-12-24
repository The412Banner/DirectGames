-keep class com.directgames.play.Screen { *; }
-keep class com.github.luben.zstd.** { *; }
-dontobfuscate
-keep class com.winlator.star.inputcontrols.BannerinWriter { *; }
# Called by name from Rust and from a page.
-keep class com.directgames.stores.Engine { *; }
-keep class com.directgames.stores.Engine$Door { *; }
# Their names are looked up from C.
-keep class com.winlator.star.widget.gpu.** { *; }
-keep class com.winlator.star.widget.MaliGpuCounters { *; }
