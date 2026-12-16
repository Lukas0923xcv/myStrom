# EnumQueryConverterFactory reads the wire value of generated enums through
# getValue(); without this rule R8 removes it and query strings go out as
# "DAY" instead of "day" (the server answers 422).
-keepclassmembers enum com.serverlukas.mystrom.api.** {
    public java.lang.String getValue();
}

# Glance finds a widget's ids by the class name of its GlanceAppWidget. R8
# merged SmallPlugWidget into MultiPlugWidget, so both lookups returned every
# widget and each one got drawn with the other layout as well.
-keep class * extends androidx.glance.appwidget.GlanceAppWidget
