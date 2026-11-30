package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

/**
 * {@code webtest.mode=gpu}: a WebView filling the window shows a page whose canvas, over a
 * #c04020 background, gets a WebGL context and clears it 60 animation frames in a row, to a
 * different color each time and #20c040 last. It then logs {@code gpu webgl=<contexts of WebGL 1
 * and 2> webgpu=<0|1, an adapter> renderer=<the GL renderer>}; without WebGL, at once. The page
 * has an https origin, so that it may ask for WebGPU.
 */
final class Gpu {
    private static final String PAGE = "<html><head><style>"
            + "body{margin:0;background:#c04020}"
            + "canvas{position:fixed;left:0;top:0;width:100%;height:100%}"
            + "</style></head><body><canvas id=c></canvas><script>"
            + "var gl2=document.createElement('canvas').getContext('webgl2');"
            + "var c=document.getElementById('c');"
            + "c.width=innerWidth;c.height=innerHeight;"
            + "var gl=c.getContext('webgl');"
            + "function done(){"
            + "var info=gl&&gl.getExtension('WEBGL_debug_renderer_info');"
            + "var r=info?gl.getParameter(info.UNMASKED_RENDERER_WEBGL):'-';"
            + "(navigator.gpu?navigator.gpu.requestAdapter():Promise.resolve(null))"
            + ".catch(function(){return null}).then(function(a){"
            + "console.log('gpu webgl='+((gl?1:0)+(gl2?1:0))+' webgpu='+(a?1:0)+' renderer='+r)})}"
            + "if(!gl){done()}else{var n=0;(function step(){"
            + "if(n<59){gl.clearColor((n*37%256)/255,(n*91%256)/255,(n*53%256)/255,1)}"
            + "else{gl.clearColor(32/255,192/255,64/255,1)}"
            + "gl.clear(gl.COLOR_BUFFER_BIT);n++;"
            + "requestAnimationFrame(n<60?step:done)})()}"
            + "</script></body></html>";

    private final Activity mActivity;

    Gpu(Activity activity) {
        mActivity = activity;
    }

    void start() {
        WebView web = new WebView(mActivity);
        mActivity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d("WebTest", message.message());
                return true;
            }
        });
        // A secure context, as WebGPU needs one (a data: URL is not).
        web.loadDataWithBaseURL("https://gpu.test/", PAGE, "text/html", null, null);
    }
}
