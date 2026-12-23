# PO token page: the bridge methods are called from JavaScript by name.
-keepclassmembers class org.sonora.android.api.potoken.PoTokenWebView$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
