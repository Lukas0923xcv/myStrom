# EnumQueryConverterFactory reads the wire value of generated enums through
# getValue(); without this rule R8 removes it and query strings go out as
# "DAY" instead of "day" (the server answers 422).
-keepclassmembers enum com.serverlukas.mystrom.api.** {
    public java.lang.String getValue();
}
