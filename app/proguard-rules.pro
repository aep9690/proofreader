# App-specific R8 rules. Library rules (JNA, uniffi) come from :rustcore's consumer-rules.pro.
# Keep line numbers so crash stack traces are readable (mapping.txt is uploaded by CI).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
