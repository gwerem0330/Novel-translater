package com.novel.translator;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.HashMap;
import java.util.Map;

/**
 * 진짜 안드로이드 WebView로 페이지를 열어 JS 실행(봇 확인 포함) 후 렌더된 HTML을 돌려준다.
 * 기본은 화면에 보이지 않게(숨김) 동작하고, visible=true면 전체화면으로 띄워 사용자가 직접 캡차를 통과하게 한다.
 * 쿠키는 WebView 공용 저장소에 남으므로 한 번 통과하면 이후 숨김 모드도 통과하는 경우가 많다.
 */
@CapacitorPlugin(name = "WebFetch")
public class WebFetchPlugin extends Plugin {
    private final Map<String, Session> sessions = new HashMap<>();

    @PluginMethod
    public void fetch(final PluginCall call) {
        final String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("url이 없습니다");
            return;
        }
        final String id = call.getString("id", String.valueOf(System.nanoTime()));
        final boolean visible = call.getBoolean("visible", false);
        final int timeout = call.getInt("timeout", visible ? 180000 : 25000);
        final String waitFor = call.getString("waitFor", "");
        getActivity().runOnUiThread(() -> {
            Session s = new Session(call, id, url, visible, timeout, waitFor);
            sessions.put(id, s);
            s.start();
        });
    }

    @PluginMethod
    public void cancel(final PluginCall call) {
        final String id = call.getString("id", "");
        getActivity().runOnUiThread(() -> {
            Session s = sessions.get(id);
            if (s != null) s.fail("CANCELED", "취소됨");
            call.resolve();
        });
    }

    private class Session {
        final PluginCall call;
        final String id, url, waitFor;
        final boolean visible;
        final long t0, deadline;
        final Handler handler = new Handler(Looper.getMainLooper());
        WebView wv;
        Dialog dlg;
        boolean done = false, challenge = false;
        int lastN = -1, stable = 0;

        Session(PluginCall call, String id, String url, boolean visible, int timeout, String waitFor) {
            this.call = call;
            this.id = id;
            this.url = url;
            this.visible = visible;
            this.waitFor = waitFor == null ? "" : waitFor;
            this.t0 = System.currentTimeMillis();
            this.deadline = t0 + timeout;
        }

        void start() {
            Activity a = getActivity();
            final boolean vis = visible;
            wv = new WebView(a) {
                @Override
                public boolean dispatchTouchEvent(MotionEvent e) {
                    // 숨김 모드에서는 터치를 가로채지 않고 아래 앱 화면으로 넘긴다
                    return vis ? super.dispatchTouchEvent(e) : false;
                }
            };
            WebSettings st = wv.getSettings();
            st.setJavaScriptEnabled(true);
            st.setDomStorageEnabled(true);
            st.setUseWideViewPort(true);
            st.setLoadWithOverviewMode(true);
            st.setBlockNetworkImage(!visible);
            // 'wv' 표식을 제거해 일반 크롬처럼 보이게 한다
            st.setUserAgentString(st.getUserAgentString().replace("; wv", ""));
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(wv, true);
            wv.setWebViewClient(new WebViewClient() {
                @Override
                public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                    if (req.isForMainFrame()) fail("LOAD", "페이지 로드 실패: " + err.getDescription());
                }
            });

            if (visible) {
                dlg = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                LinearLayout root = new LinearLayout(a);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setBackgroundColor(Color.WHITE);
                TextView tv = new TextView(a);
                tv.setText("보안 확인(캡차)을 통과하면 자동으로 닫힙니다.");
                tv.setTextColor(Color.BLACK);
                tv.setPadding(24, 16, 24, 16);
                Button ok = new Button(a);
                ok.setText("확인 완료 → 가져오기");
                ok.setOnClickListener(x -> grab());
                Button cancel = new Button(a);
                cancel.setText("취소");
                cancel.setOnClickListener(x -> fail("CANCELED", "사용자가 취소함"));
                root.addView(tv);
                root.addView(ok);
                root.addView(cancel);
                root.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                dlg.setContentView(root);
                dlg.setOnCancelListener(x -> fail("CANCELED", "사용자가 취소함"));
                dlg.show();
            } else {
                wv.setAlpha(0.01f);
                a.addContentView(wv, new FrameLayout.LayoutParams(480, 800));
            }
            wv.loadUrl(url);
            handler.postDelayed(this::poll, 1500);
        }

        void poll() {
            if (done) return;
            String sel = waitFor.isEmpty() ? "true" : "!!document.querySelector(" + JSONObject.quote(waitFor) + ")";
            String js = "(function(){try{var d=document,h=d.documentElement?d.documentElement.outerHTML:'';"
                    + "var c=/just a moment|attention required|access denied|verify you are human|security check|잠시만 기다|보안 확인/i.test(d.title||'')"
                    + "||(h.length<150000&&/_cf_chl_opt|challenge-form|cf-turnstile|cf-browser-verification/.test(h));"
                    + "return JSON.stringify({n:h.length,r:d.readyState,c:c,w:" + sel + "});}"
                    + "catch(e){return JSON.stringify({n:0,r:'x',c:false,w:false});}})()";
            wv.evaluateJavascript(js, val -> {
                if (done) return;
                try {
                    Object o = new JSONTokener(val).nextValue();
                    JSONObject j = new JSONObject((String) o);
                    boolean ch = j.optBoolean("c");
                    int n = j.optInt("n");
                    boolean ready = "complete".equals(j.optString("r"));
                    long el = System.currentTimeMillis() - t0;
                    boolean w = j.optBoolean("w") || el > 12000; // 선택자는 12초까지만 기다림
                    challenge = ch;
                    if (!ch && ready && w && n > 500) {
                        stable = (n == lastN) ? stable + 1 : 0;
                        lastN = n;
                        if (stable >= 2 && el > 2500) {
                            grab();
                            return;
                        }
                    } else {
                        stable = 0;
                        lastN = n;
                    }
                } catch (Exception e) {
                    // 무시하고 다시 확인
                }
                if (System.currentTimeMillis() > deadline) {
                    timeout();
                    return;
                }
                handler.postDelayed(this::poll, 1000);
            });
        }

        void timeout() {
            if (challenge) fail("CHALLENGE", "보안 확인(봇 차단)을 통과하지 못했습니다");
            else grab(); // 시간이 다 됐어도 가져온 만큼은 반환
        }

        void grab() {
            if (done) return;
            wv.evaluateJavascript("document.documentElement.outerHTML", val -> {
                if (done) return;
                try {
                    Object o = new JSONTokener(val).nextValue();
                    String html = (o instanceof String) ? (String) o : "";
                    JSObject r = new JSObject();
                    r.put("html", html);
                    r.put("url", wv.getUrl());
                    r.put("title", wv.getTitle());
                    finish();
                    call.resolve(r);
                } catch (Exception e) {
                    fail("GRAB", "HTML 추출 실패: " + e.getMessage());
                }
            });
        }

        void fail(String code, String msg) {
            if (done) return;
            finish();
            call.reject(msg, code);
        }

        void finish() {
            done = true;
            handler.removeCallbacksAndMessages(null);
            sessions.remove(id);
            try { CookieManager.getInstance().flush(); } catch (Exception e) { }
            try {
                wv.stopLoading();
                ViewGroup p = (ViewGroup) wv.getParent();
                if (p != null) p.removeView(wv);
                wv.destroy();
            } catch (Exception e) { }
            try {
                if (dlg != null) {
                    dlg.setOnCancelListener(null);
                    dlg.dismiss();
                }
            } catch (Exception e) { }
        }
    }
}
