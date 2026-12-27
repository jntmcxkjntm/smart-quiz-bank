package com.quizbank.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.webkit.WebViewAssetLoader;

/**
 * 智能题库 · Android WebView 壳
 *
 * 实现要点（对应打包要求）：
 *  1. WebSettings：
 *     - setJavaScriptEnabled(true)              页面是纯 JS 单页应用，必须开启
 *     - setDomStorageEnabled(true)              支持 localStorage
 *     - setDatabaseEnabled(true)                支持 IndexedDB / WebSQL 数据库
 *     - setAllowFileAccess(true)                允许 file:///android_asset/ 访问（保留兼容）
 *     - setTextZoom(100)                        规避 MIUI/HyperOS 字体缩放导致布局错乱
 *  2. WebViewAssetLoader：以 https://appassets.androidplatform.net/ 提供 assets，
 *     页面拥有真实 https origin，IndexedDB 才不会被 Chromium 以“opaque origin”拒绝；
 *     （file:// 下 indexedDB.open 会抛 SecurityError）
 *  3. Manifest 中 windowSoftInputMode="adjustResize"（见 AndroidManifest.xml），
 *     并显式关闭 edge-to-edge，保证键盘弹出时 WebView 整体上推。
 *  4. 物理返回键：优先交给页面内的 window.__handleAppBack() 处理
 *     （关闭弹层 -> 回到首页 Tab），首页再按一次才退出 App。
 *  5. 深色模式：JS 监听 <html data-theme> 变化，通过 Android 桥通知原生，
 *     同步状态栏 / 导航栏背景与图标颜色，避免顶部白条。
 */
public class MainActivity extends Activity {

    private WebView webView;
    private WebViewAssetLoader assetLoader;

    // 网页 <input type="file"> 选择器回调（onShowFileChooser 用）
    private static final int REQUEST_FILE_CHOOSER = 10001;
    private ValueCallback<Uri[]> filePathCallback;

    // 页面 light / dark 主题对应的背景色（与页面 --bg 一致）
    private static final int BG_LIGHT = Color.parseColor("#F5F6F8");
    private static final int BG_DARK = Color.parseColor("#0E1014");

    /**
     * 注入到页面中的脚本（不修改用户 HTML 原件）：
     *  A. 返回键桥接 window.__handleAppBack()
     *  B. 监听 <html data-theme> 变化，调用 window.Android.onTheme(light|dark)
     */
    private static final String INJECT_JS =
            "(function(){" +
            "  if (window.__appBridgeInstalled) return;" +
            "  window.__appBridgeInstalled = true;" +

            /* ---------- A. 返回键桥接 ---------- */
            "  var stack = ['home'];" +
            "  var origSwitch = window.switchTab;" +
            "  if (typeof origSwitch === 'function') {" +
            "    window.switchTab = function(tab){" +
            "      try {" +
            "        if (!stack.length || stack[stack.length-1] !== tab) stack.push(tab);" +
            "        if (stack.length > 8) stack.shift();" +
            "      } catch(e){}" +
            "      return origSwitch.apply(this, arguments);" +
            "    };" +
            "  }" +
            "  window.__handleAppBack = function(){" +
            "    try {" +
            "      var EL = window.EL || {};" +
            "      if (EL.quizSetMask && EL.quizSetMask.style.display !== 'none') {" +
            "        EL.quizSetMask.style.display = 'none'; return true;" +
            "      }" +
            "      if (EL.qDirMask && EL.qDirMask.style.display !== 'none') {" +
            "        EL.qDirMask.style.display = 'none'; return true;" +
            "      }" +
            "      if (EL.modalMask && EL.modalMask.classList.contains('show')) {" +
            "        EL.modalMask.classList.remove('show');" +
            "        if (typeof window.modalCb !== 'undefined') window.modalCb = null;" +
            "        return true;" +
            "      }" +
            "      var activeView = document.querySelector('.view.active');" +
            "      if (activeView && activeView.id !== 'view-home') {" +
            "        stack = ['home'];" +
            "        if (window.switchTab) window.switchTab('home');" +
            "        return true;" +
            "      }" +
            "    } catch(e){}" +
            "    return false;" +
            "  };" +

            /* ---------- B. 主题监听 ---------- */
            "  function reportTheme(){" +
            "    try {" +
            "      var t = document.documentElement.getAttribute('data-theme') || 'light';" +
            "      if (window.Android && window.Android.onTheme) window.Android.onTheme(t);" +
            "    } catch(e){}" +
            "  }" +
            "  reportTheme();" +
            "  try {" +
            "    new MutationObserver(reportTheme).observe(document.documentElement," +
            "      { attributes: true, attributeFilter: ['data-theme'] });" +
            "  } catch(e){}" +
            "})();";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 关闭 edge-to-edge（API 30+），保证 adjustResize 在 Android 15/16/17 上按预期工作
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(true);
        }

        webView = new WebView(this);
        webView.setBackgroundColor(BG_LIGHT);
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);

        // ---------- 要求 1：WebSettings ----------
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage
        s.setDatabaseEnabled(true);            // IndexedDB / 数据库存储
        s.setAllowFileAccess(true);            // file:///android_asset/
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);            // 配合页面 viewport meta 正确缩放
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);                    // 规避 HyperOS 字体缩放导致布局错乱
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        WebView.setWebContentsDebuggingEnabled(true); // 便于 chrome://inspect 调试

        // ---------- 主题桥接：JS -> 原生 ----------
        webView.addJavascriptInterface(new AppBridge(), "Android");

        // ---------- 要求 2：WebViewAssetLoader（真实 origin，IndexedDB 可用） ----------
        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // 注入返回键桥接与主题监听（幂等）
                view.evaluateJavascript(INJECT_JS, null);
            }
        });
        // ---------- 文件选择器：<input type="file"> 必须实现 onShowFileChooser，否则点击无反应 ----------
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                // 上一次回调未释放时先置空，否则 input 会卡死、再次点击无反应
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                }
                filePathCallback = callback;

                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                // .json 文件在 HyperOS 文件管理器里常被识别为 octet-stream / text/plain，
                // 这里用 */* 放开，保证 .json 能被看到（页面侧 accept 已限制）
                intent.setType("*/*");
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }

                try {
                    startActivityForResult(intent, REQUEST_FILE_CHOOSER);
                } catch (Exception e) {
                    // 设备无可用文件管理器
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        FrameLayout.LayoutParams lp =
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        setContentView(webView, lp);

        // 通过 appassets 域名加载，页面 origin = https://appassets.androidplatform.net
        webView.loadUrl("https://appassets.androidplatform.net/index.html");

        // ---------- 要求 4：返回键（Android 13+ 预测性返回通道） ----------
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    this::handleBackPressed);
        }
    }

    /** JS 注入到页面的原生桥接对象（方法在后台线程执行，更新 UI 需切回主线程）。 */
    private class AppBridge {
        @JavascriptInterface
        public void onTheme(final String theme) {
            runOnUiThread(() -> applySystemBarTheme("dark".equals(theme)));
        }
    }

    /** 同步状态栏 / 导航栏颜色与图标明暗，与页面主题一致。 */
    private void applySystemBarTheme(boolean dark) {
        int bg = dark ? BG_DARK : BG_LIGHT;
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        webView.setBackgroundColor(bg);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int navFlag = Build.VERSION.SDK_INT >= 30
                        ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0;
                if (dark) {
                    // 深色背景 -> 浅色图标
                    controller.setSystemBarsAppearance(0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | navFlag);
                } else {
                    // 浅色背景 -> 深色图标
                    controller.setSystemBarsAppearance(
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | navFlag,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | navFlag);
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int flags = getWindow().getDecorView().getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    /**
     * 统一返回处理：
     * 1) WebView 有历史记录先 webView.goBack()；
     * 2) 否则问页面：弹层 -> 关弹层；非首页 -> 回首页；
     * 3) 页面不消费（已在首页）-> 退出 App。
     */
    private void handleBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }
        webView.evaluateJavascript(
                "(function(){ if (window.__handleAppBack) { " +
                        "return window.__handleAppBack() ? '1' : '0'; } return '0'; })();",
                value -> {
                    if (value == null || !value.contains("1")) {
                        // 已在首页且无弹层：再按一次退出程序
                        finish();
                    }
                });
    }

    /**
     * 兼容通道（Android 12 及以下、未启用预测性返回的 ROM）。
     * 只要 onBackPressed 被调用都走统一逻辑；
     * 33+ 已注册 OnBackInvokedCallback 且系统走该通道时，本方法不会再被调用。
     */
    @Override
    public void onBackPressed() {
        handleBackPressed();
    }

    /** 文件选择器返回结果：把选中的文件 Uri 交回 WebView（取消时也必须回调 null，否则 input 卡死）。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_FILE_CHOOSER) {
            if (filePathCallback != null) {
                Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            ((ViewGroup) webView.getParent()).removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
