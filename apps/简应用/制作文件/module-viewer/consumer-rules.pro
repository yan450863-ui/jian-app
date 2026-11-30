# Existing Markdown implementation lives in the host sources; avoid a library-to-app cycle.
-keep class cn.jianapp.MarkdownActivity {
    public static boolean isDocumentPackSupported(android.content.Context);
    public static android.content.Intent newDocumentIntent(android.content.Context, java.lang.String, java.lang.String);
}
