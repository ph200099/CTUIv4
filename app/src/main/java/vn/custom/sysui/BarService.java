package vn.custom.sysui;

import android.accessibilityservice.AccessibilityService;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.camera2.*;
import android.media.*;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.net.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.*;
import android.service.notification.*;
import android.telephony.*;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.hardware.display.DisplayManager;
import android.widget.*;
import android.animation.ValueAnimator;
import android.transition.TransitionManager;
import android.graphics.Rect;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import android.media.session.PlaybackState;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

public class BarService extends AccessibilityService {
    static BarService me;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout root;
    private View content, dots, dimView;
    private LinearLayout bar, left;
    private View icons;
    private TextView clock;
    private float p, downX, downY;
    private int mode; // 0 thông báo, 1 điều khiển, 2 mở rộng, 3 trình phát
    private float pos, startPos, rawX, rawY;
    private boolean paging, fired, rawOn, stockOpen;
    private volatile boolean reading;
    private java.lang.Process touch;
    private ValueAnimator pa, anim;
    private final Set<String> expanded = new HashSet<>();
    private SharedPreferences.OnSharedPreferenceChangeListener prefsListener;
    private boolean torch, charging;
    private int level, cell, gap, x0, y0;
    private VelocityTracker vt;
    final ViewGroup[] waves = new ViewGroup[4];
    private final ScrollView[] scrolls = new ScrollView[3];
    private MediaController player;
    private ImageView mArt, mPlay;
    private TextView mTitle, mArtist;
    private Slider volume;
    private boolean armed, held, closing, hot, rawCc, npCard;
    private Runnable noteBind;
    private int orient;
    private final Map<String, String> shellState = new HashMap<>();
    private static final String DIM = "reduce_bright_colors_activated", DIMLV = "reduce_bright_colors_level";

    private final CameraManager.TorchCallback torchCb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean on) { if (id.equals("0")) torch = on; }
    };
    private final ConnectivityManager.NetworkCallback netCb = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { update(); }
        @Override public void onLost(Network n) { update(); }
    };
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if ("vn.custom.sysui.HOTSPOT_STATE".equals(a)) {
                String on = String.valueOf(i.getExtras() == null ? null : i.getExtras().get("on"));
                hot = on.equals("1") || on.equalsIgnoreCase("true");
                refresh();
                return;
            }
            if ("android.net.wifi.WIFI_AP_STATE_CHANGED".equals(a)) { hot = i.getIntExtra("wifi_state", 11) == 13; refresh(); return; }
            if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
                level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
            if ("android.media.VOLUME_CHANGED_ACTION".equals(a)) { syncVolume(); return; }
            if (Intent.ACTION_SCREEN_OFF.equals(a)) { closePanel(); hideBar(); }
            else {
                if (allowed()) showBar();
                if (Intent.ACTION_SCREEN_ON.equals(a) && locked()) awaitUnlock(300);
            }
            update();
        }
    };

    @Override protected void onServiceConnected() {
        me = this;
        wm = getSystemService(WindowManager.class);
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        for (String a : new String[]{Intent.ACTION_TIME_TICK, Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT, "android.media.VOLUME_CHANGED_ACTION", "android.net.wifi.WIFI_AP_STATE_CHANGED"}) f.addAction(a);
        orient = getResources().getConfiguration().orientation;
        registerReceiver(receiver, f, Context.RECEIVER_EXPORTED); // toàn broadcast hệ thống được bảo vệ
        registerReceiver(receiver, new IntentFilter("vn.custom.sysui.HOTSPOT_STATE"), Context.RECEIVER_EXPORTED);
        prefsListener = (sp, k) -> { if (root != null || (k != null && k.startsWith("ap"))) return; if ("block".equals(k) && Shell.ready()) Shell.block(pref("block", 0) == 1); startTouch(); hideBar(); if (allowed()) showBar(); };
        getSharedPreferences("ui", 0).registerOnSharedPreferenceChangeListener(prefsListener);
        getSystemService(CameraManager.class).registerTorchCallback(torchCb, null);
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(netCb, new Handler(getMainLooper()));
        getSystemService(AudioManager.class).registerAudioDeviceCallback(audioCb, new Handler(getMainLooper()));
        More.load(this);
        readState();
        if (allowed()) showBar();
    }

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private int pref(String k, int d) { return getSharedPreferences("ui", 0).getInt(k, d); }
    private void haptic(int type) {
        if (pref("haptic", 1) == 0) return;
        View v = root != null ? root : bar;
        if (v != null) v.performHapticFeedback(type);
    }

    private WindowManager.LayoutParams params(int height) {
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(-1, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.TOP;
        l.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        l.setFitInsetsTypes(0);
        return l;
    }

    TextView text(String s, float sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.WHITE);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private String now(String f) { return new SimpleDateFormat(f, new Locale("vi")).format(new Date()); }

    private void showBar() {
        if (bar != null || stockOpen) return;
        boolean land = landscape();
        int id = land ? getResources().getIdentifier("status_bar_height_landscape", "dimen", "android") : 0;
        if (id == 0) id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int sh = id > 0 ? getResources().getDimensionPixelSize(id) : dp(32), extra = dp(pref("touch", 20)) / (land ? 2 : 1);
        LayerDrawable bg = new LayerDrawable(new Drawable[]{new ColorDrawable(Color.BLACK)});
        bg.setLayerHeight(0, sh);
        bg.setLayerGravity(0, Gravity.TOP);
        bar.setBackground(bg);
        bar.setPadding(dp(land ? 44 : 24), 0, dp(land ? 44 : 18), extra);
        clock = text("", 15, true);
        left = new LinearLayout(this);
        icons = new StatusIcons();
        bar.addView(clock);
        bar.addView(left);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bar.addView(icons, new LinearLayout.LayoutParams(dp(74), dp(16)));
        bar.setOnTouchListener((v, e) -> drag(e, true));
        bar.setOnApplyWindowInsetsListener((v, in) -> {
            boolean shown = in.isVisible(WindowInsets.Type.statusBars());
            v.setAlpha(shown ? 1 : 0);
            // Toàn màn hình (game, video): chỉ chừa mép mỏng để không chặn cảm ứng
            int h = shown ? sh + extra : dp(10);
            WindowManager.LayoutParams l = (WindowManager.LayoutParams) v.getLayoutParams();
            if (l.height != h) { l.height = h; v.post(() -> { if (v == bar) wm.updateViewLayout(v, l); }); }
            return in;
        });
        wm.addView(bar, params(sh + extra));
        update();
    }

    private void hideBar() { if (bar != null) { wm.removeView(bar); bar = null; } }

    private List<StatusBarNotification> notes() {
        List<StatusBarNotification> out = new ArrayList<>();
        if (Notes.me == null || locked()) return out; // không lộ thông báo trên màn hình khoá
        try {
            for (StatusBarNotification n : Notes.me.getActiveNotifications())
                if ((n.getNotification().flags & (Notification.FLAG_GROUP_SUMMARY | Notification.FLAG_ONGOING_EVENT)) == 0
                        || n.getNotification().extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) out.add(n);
        } catch (Exception ignored) {}
        return out;
    }

    void update() {
        if (bar == null) return;
        clock.setText(now("HH:mm"));
        icons.invalidate();
        left.removeAllViews();
        if (pref("nicons", 1) == 0) return;
        Set<String> seen = new HashSet<>();
        for (StatusBarNotification n : notes()) {
            if (seen.size() >= 3 || !seen.add(n.getPackageName())) continue;
            try {
                ImageView i = new ImageView(this);
                i.setImageDrawable(getPackageManager().getApplicationIcon(n.getPackageName()));
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(14), dp(14));
                l.leftMargin = dp(5);
                left.addView(i, l);
            } catch (Exception ignored) {}
        }
    }

    boolean landscape() { return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE; }
    Rect screen() { return wm.getMaximumWindowMetrics().getBounds(); }
    private boolean allowed() { return !locked() || pref("lockScreen", 1) == 1; }

    // Kiểm tra liên tục sau khi bật màn hình để hiện lại ngay lúc mở khoá
    private void awaitUnlock(int tries) {
        if (!locked()) { showBar(); update(); return; }
        if (tries > 0 && getSystemService(android.os.PowerManager.class).isInteractive()) later(() -> awaitUnlock(tries - 1), 200);
    }

    private boolean locked() { return getSystemService(KeyguardManager.class).isKeyguardLocked(); }

    // Vuốt chỉ kích hoạt animation, không bám ngón tay, nên vuốt nhanh hay chậm đều mượt
    private boolean drag(MotionEvent e, boolean fromBar) {
        if (vt == null) vt = VelocityTracker.obtain();
        MotionEvent c = MotionEvent.obtain(e);
        c.setLocation(e.getRawX(), e.getRawY());
        vt.addMovement(c);
        c.recycle();
        int a = e.getActionMasked();
        float w = screen().width();
        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
        if (a == MotionEvent.ACTION_DOWN) {
            downX = e.getRawX();
            downY = e.getRawY();
            fired = paging = lifting = false;
            armed = !fromBar;
            if (fromBar) mode = downX < w * (100 - pref("ccZone", 50)) / 100f ? 0 : 1;
        } else if (a == MotionEvent.ACTION_MOVE && fromBar) {
            // bảng đi theo ngón tay nên kéo mạnh hay nhẹ đều nhận
            if (!fired && dy > dp(8) && dy > Math.abs(dx) * .8f) {
                fired = true;
                haptic(HapticFeedbackConstants.CONTEXT_CLICK);
                openPanel();
                closing = false;
            }
            if (fired && root != null) { stop(); setP(Math.max(0, Math.min(1, dy / travel()))); }
        } else if (a == MotionEvent.ACTION_MOVE && !fired) {
            if (!paging && !lifting && -dy > dp(8) && -dy > Math.abs(dx)) {
                lifting = true;
                lift0 = dy;
                stop();
            } else if (!paging && !lifting && mode < 3 && Math.abs(dx) > dp(10) && Math.abs(dx) > Math.abs(dy)) {
                paging = true;
                if (pa != null) pa.cancel();
                startPos = pos;
            }
            if (lifting && root != null) setP(Math.max(0, Math.min(1, 1 + (dy - lift0) / travel())));
            if (paging && root != null && mode < 3) setPos((ViewGroup) content, Math.max(-.1f, Math.min(2.1f, startPos - dx / w)));
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            vt.computeCurrentVelocity(1000);
            if (fromBar) {
                float vy = vt.getYVelocity();
                if (!fired && a == MotionEvent.ACTION_UP && dy > dp(8) && dy > Math.abs(dx) * .8f) { openPanel(); animateTo(1); }
                else if (fired) animateTo(a == MotionEvent.ACTION_UP && (vy < -dp(250) || (vy < dp(200) && dy < dp(36))) ? 0 : 1);
            }
            if (!fromBar && !fired && root != null) {
                if (lifting) {
                    float vy = vt.getYVelocity();
                    animateTo(a == MotionEvent.ACTION_UP && (vy < -dp(250) || (vy < dp(250) && p < .7f)) ? 0 : 1);
                } else if (paging) {
                    int to = Math.round(pos - vt.getXVelocity() / w * .2f);
                    settle(Math.max(Math.max(0, mode - 1), Math.min(Math.min(2, mode + 1), to)));
                } else if (mode == 3 && Math.abs(dx) > dp(60)) swap(1);
                else if (a == MotionEvent.ACTION_UP && armed && Math.abs(dx) < dp(10) && Math.abs(dy) < dp(10)) animateTo(0);
            }
            vt.recycle();
            vt = null;
            paging = armed = lifting = false;
        }
        return true;
    }

    private boolean lifting;
    private float lift0;
    private float travel() { return screen().height() * .4f; } // bằng quãng bảng trượt, nên bám đúng 1:1

    private void setPos(ViewGroup g, float v) {
        pos = v;
        float w = screen().width();
        for (int i = 0; i < 3; i++) {
            View page = g.getChildAt(i);
            float d = Math.min(1, Math.abs(i - v));
            page.setVisibility(d < 1 ? View.VISIBLE : View.INVISIBLE);
            page.setTranslationX((i - v) * w);
            page.setAlpha(1 - .7f * d);
            page.setScaleX(1 - .08f * d);
            page.setScaleY(1 - .08f * d);
        }
        dots.invalidate();
    }

    private void settle(int to) {
        if (to != mode) haptic(HapticFeedbackConstants.CLOCK_TICK);
        mode = to;
        pa = ValueAnimator.ofFloat(pos, to);
        pa.setDuration(320);
        pa.setInterpolator(new OvershootInterpolator(.6f));
        pa.addUpdateListener(x -> { if (root != null && mode < 3) setPos((ViewGroup) content, (float) x.getAnimatedValue()); });
        pa.start();
    }

    // Đọc cảm ứng thô qua Shizuku: biết đúng vị trí ngón tay, không cần bảng gốc
    private void startTouch() {
        if (reading || (pref("home", 1) == 0 && pref("ccH", 160) == 0) || !Shell.ready()) return;
        reading = true;
        if (pref("block", 0) == 1) Shell.block(true);
        Handler ui = new Handler(getMainLooper());
        android.graphics.Rect screen = wm.getMaximumWindowMetrics().getBounds();
        // Tấm cảm ứng luôn theo chiều dọc, dù màn hình đang xoay
        float sw = Math.min(screen.width(), screen.height()), sh = Math.max(screen.width(), screen.height());
        new Thread(() -> {
            try {
                String dev = null, cur = null;
                float mx = 0, my = 0;
                BufferedReader r = new BufferedReader(new InputStreamReader(Shell.start("getevent -lp").getInputStream()));
                for (String l; (l = r.readLine()) != null; ) {
                    if (l.startsWith("add device")) cur = l.substring(l.indexOf("/dev")).trim();
                    if (l.contains("ABS_MT_POSITION_X")) { dev = cur; mx = Float.parseFloat(l.replaceAll(".*max (\\d+).*", "$1")); }
                    if (l.contains("ABS_MT_POSITION_Y")) my = Float.parseFloat(l.replaceAll(".*max (\\d+).*", "$1"));
                }
                touch = Shell.start("exec cat " + dev);
                DataInputStream in = new DataInputStream(touch.getInputStream());
                byte[] b = new byte[24];
                int slot = 0, act = -1;
                float x = 0, y = 0;
                while (true) {
                    in.readFully(b);
                    ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                    int type = bb.getShort(16), code = bb.getShort(18), val = bb.getInt(20);
                    if (type == 3) {
                        if (code == 47) slot = val;
                        else if (slot == 0 && code == 57) act = val < 0 ? 1 : 0;
                        else if (slot == 0 && code == 53) x = val * sw / mx;
                        else if (slot == 0 && code == 54) y = val * sh / my;
                    } else if (type == 0 && code == 0) {
                        final int action = act >= 0 ? act : 2;
                        final float fx = x, fy = y;
                        act = -1;
                        ui.post(() -> raw(action, fx, fy));
                    }
                }
            } catch (Exception e) { android.util.Log.e("CSUI", "touch", e); }
            reading = false;
            touch = null;
        }).start();
    }

    private void raw(int action, float x, float y) {
        int rot = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRotation();
        float nw = Math.min(screen().width(), screen().height()), nh = Math.max(screen().width(), screen().height());
        float tx = x, ty = y;
        if (rot == Surface.ROTATION_90) { x = ty; y = nw - tx; }
        else if (rot == Surface.ROTATION_270) { x = nh - ty; y = tx; }
        else if (rot == Surface.ROTATION_180) { x = nw - tx; y = nh - ty; }
        if (action == MotionEvent.ACTION_DOWN) {
            rawOn = rawCc = false;
            // góc trên phải: chỉ quan sát cảm ứng nên không chặn nút của app bên dưới
            if (root == null && bar != null && bar.getAlpha() > 0 && y > bar.getHeight() && y < dp(pref("ccH", 160))
                    && x > screen().width() * (100 - pref("ccZone", 50)) / 100f) rawOn = rawCc = true;
            else if (root == null && bar != null && pref("home", 1) == 1 && y > dp(60)) {
                clearCache(); // lấy cây giao diện mới nhất
                AccessibilityNodeInfo n = getRootInActiveWindow();
                android.content.pm.ResolveInfo home = getPackageManager().resolveActivity(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
                rawOn = n != null && home != null && home.activityInfo.packageName.equals(String.valueOf(n.getPackageName())) && !appList(n, 0);
            }
            rawX = x;
            rawY = y;
        }
        if (!rawOn) return;
        boolean ok = y - rawY >= dp(rawCc ? 10 : 24) && Math.abs(x - rawX) <= (y - rawY) * (rawCc ? 1.2f : .6f);
        if (action == MotionEvent.ACTION_MOVE && !fired && !ok) return;
        if (action == MotionEvent.ACTION_UP && !fired && !ok) action = MotionEvent.ACTION_CANCEL;
        MotionEvent e = MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), action, x, y, 0);
        drag(e, true);
        if (action == MotionEvent.ACTION_DOWN) mode = rawCc ? 1 : pref("homeMode", 0);
        e.recycle();
    }

    // Đang mở ngăn kéo: màn hình chính có một danh sách ứng dụng cuộn dọc cỡ lớn đang hiện
    private boolean appList(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 14 || !n.isVisibleToUser()) return false;
        String c = String.valueOf(n.getClassName());
        if (c.endsWith("RecyclerView") || c.endsWith("GridView") || c.endsWith("ListView")) {
            android.graphics.Rect r = new android.graphics.Rect();
            n.getBoundsInScreen(r);
            AccessibilityNodeInfo.CollectionInfo ci = n.getCollectionInfo();
            if (r.height() > screen().height() * .4f && r.width() > screen().width() * .6f && r.top < screen().height() / 2
                    && (ci == null || ci.getRowCount() != 1)) return true;
        }
        for (int i = 0; i < n.getChildCount(); i++) if (appList(n.getChild(i), depth + 1)) return true;
        return false;
    }

    private void openPanel() {
        stop();
        if (root != null) { refresh(); return; }
        p = 0;
        try {
            held = false;
            FrameLayout r = new FrameLayout(this) {
                @Override public boolean dispatchTouchEvent(MotionEvent e) {
                    int a = e.getActionMasked();
                    held = a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL;
                    return super.dispatchTouchEvent(e);
                }
            };
            r.setOnTouchListener((v, e) -> drag(e, false));
            View c = build();
            r.addView(c);
            lp = params(-1);
            lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            wm.addView(r, lp);
            root = r;
            content = c;
            setP(0);
            readState();
            More.load(this);
        } catch (Exception ex) { android.util.Log.e("CSUI", "open", ex); }
    }

    private void swap(int m) {
        if (m == mode || root == null) return;
        int dir = m > mode ? 1 : -1;
        mode = m;
        haptic(HapticFeedbackConstants.CONTEXT_CLICK);
        refresh();
        content.setTranslationX(dir * dp(140));
        content.setAlpha(0);
        content.animate().translationX(0).alpha(1).setInterpolator(new OvershootInterpolator(1)).setDuration(340).start();
    }

    // Cả bảng trượt từ trên xuống
    private void setP(float v) {
        p = v;
        float c = Math.max(0, Math.min(1, v));
        boolean blur = wm.isCrossWindowBlurEnabled();
        root.setBackgroundColor(Color.argb((int) (c * (blur ? pref("dim", 80) : 225)), 0, 0, 0));
        // đổi độ mờ theo nấc: cập nhật cửa sổ mỗi khung hình gây giật
        int r = blur ? Math.round(c * 6) * pref("blur", 130) / 6 : 0;
        if (lp.getBlurBehindRadius() != r) { lp.setBlurBehindRadius(r); wm.updateViewLayout(root, lp); }
        content.setAlpha(Math.min(1, c * 1.6f));
        content.setTranslationY((v - 1) * screen().height() * .4f);
        ViewGroup g = waves[mode];
        if (g != null && !closing) for (int i = 0; i < g.getChildCount(); i++)
            g.getChildAt(i).setTranslationY((v - 1) * dp(pref("wave", 3)) * Math.min(i, 16));
    }

    private void animateTo(float to) {
        stop();
        if (root == null) return;
        closing = to == 0;
        content.setLayerType(closing ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
        if (to == 0) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        wm.updateViewLayout(root, lp);
        ValueAnimator a = ValueAnimator.ofFloat(p, to);
        int ms = pref("dur", 380);
        a.setDuration(to == 1 ? ms : Math.max(240, ms * 3 / 4));
        a.setInterpolator(to == 1 ? new OvershootInterpolator(pref("bounce", 18) / 30f) : new PathInterpolator(.25f, .6f, .3f, 1f));
        a.addUpdateListener(x -> { if (root != null) setP((float) x.getAnimatedValue()); });
        a.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(Animator x) { if (!cancelled && to == 0) closePanel(); }
        });
        anim = a;
        root.post(() -> { if (anim == a) a.start(); }); // đợi khung đầu dựng xong
    }

    private void stop() { ValueAnimator a = anim; anim = null; if (a != null) a.cancel(); }

    void closePanel() {
        stop();
        if (pa != null) pa.cancel();
        watch(null);
        if (root != null) { wm.removeView(root); root = null; }
        volume = null;
    }

    private void refresh() {
        if (root == null) return;
        if (held) { later(this::refresh, 250); return; }
        armed = false;
        int[] y = new int[3];
        for (int i = 0; i < 3; i++) if (scrolls[i] != null) y[i] = scrolls[i].getScrollY();
        root.removeView(content);
        content = build();
        root.addView(content);
        setP(p); // giữ đúng vị trí nếu đang giữa animation
        if (mode < 3) content.post(() -> { for (int i = 0; i < 3; i++) scrolls[i].scrollTo(0, y[i]); });
    }

    // Không cuộn được thì nhường cảm ứng cho bảng (chạm để đóng, vuốt ngang đổi trang)
    class Scroll extends ScrollView {
        Scroll() { super(BarService.this); setVerticalScrollBarEnabled(false); }
        @Override public boolean onTouchEvent(MotionEvent e) {
            return (canScrollVertically(1) || canScrollVertically(-1)) && super.onTouchEvent(e);
        }
    }

    private View build() {
        watch(null);
        mTitle = null;
        noteBind = null;
        npCard = false;
        if (mode == 3) return playerView();
        FrameLayout f = new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    fired = paging = armed = false;
                    return false;
                }
                if (e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
                float dx = Math.abs(e.getRawX() - downX), dy = e.getRawY() - downY;
                // vuốt lên từ vùng đáy luôn đóng, kể cả khi trang đang cuộn được
                boolean scrollable = scrolls[mode] != null && scrolls[mode].canScrollVertically(1);
                if ((!scrollable || downY > screen().height() - dp(80)) && -dy > dp(12) && -dy > dx) return true;
                return mode > 0 && dx > dp(10) && dx > Math.abs(dy);
            }
            @Override public boolean hasOverlappingRendering() { return false; }
        };
        f.setOnTouchListener((v, e) -> drag(e, false));
        dots = new View(this) {
            final Paint paint = new Paint(1);
            @Override protected void onDraw(Canvas c) {
                for (int i = 0; i < 3; i++) {
                    paint.setColor(Color.argb((int) (255 - 175 * Math.min(1, Math.abs(i - pos))), 255, 255, 255));
                    c.drawCircle(getWidth() / 2f + (i - 1) * dp(14), getHeight() / 2f, dp(3), paint);
                }
            }
        };
        f.addView(notifications(), new FrameLayout.LayoutParams(-1, -1));
        f.addView(controls(), new FrameLayout.LayoutParams(-1, -1));
        f.addView(More.page(this), new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams d = new FrameLayout.LayoutParams(dp(60), dp(12), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        d.bottomMargin = dp(14);
        f.addView(dots, d);
        setPos(f, mode);
        return f;
    }

    Drawable glass(float radius) {
        return new Glass(dp(Math.min(radius, pref("radius", 30))), pref("fill", 30), pref("rim", 170), dp(1.2f));
    }

    private int accent() {
        int c = pref("accent", 0), blue = 0xFF0A84FF;
        if (c != 0) return c;
        try {
            float[] h = new float[3];
            Color.colorToHSV(WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                    .getPrimaryColor().toArgb(), h);
            if (h[1] < .12f) return blue;
            h[1] = Math.max(.6f, h[1]);
            h[2] = Math.max(.9f, h[2]);
            return Color.HSVToColor(h);
        } catch (Exception e) { return blue; }
    }

    private TextView marquee(String s, float sp, boolean bold) {
        TextView t = text(s, sp, bold);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        t.setMarqueeRepeatLimit(-1);
        t.setSelected(true);
        t.setGravity(Gravity.CENTER);
        t.setHorizontalFadingEdgeEnabled(true);
        return t;
    }

    void press(View v, Runnable action) {
        v.setOnClickListener(x -> { haptic(HapticFeedbackConstants.CONFIRM); action.run(); });
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) x.animate().scaleX(.88f).scaleY(.88f).setDuration(90).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                x.animate().scaleX(1).scaleY(1).setInterpolator(new OvershootInterpolator(3)).setDuration(300).start();
            return false;
        });
    }

    private void place(FrameLayout g, View v, int col, int row, int w, int h, int inset) {
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(
                w * cell + (w - 1) * gap - 2 * inset, h * cell + (h - 1) * gap - 2 * inset);
        l.leftMargin = x0 + col * (cell + gap) + inset;
        l.topMargin = y0 + row * (cell + gap) + inset;
        g.addView(v, l);
    }

    private Drawable circle(boolean on) {
        if (!on) return glass(45);
        GradientDrawable d = new GradientDrawable();
        d.setColor(accent());
        d.setCornerRadius(dp(pref("radius", 30)));
        return d;
    }

    private View tile(String label, Drawable icon, boolean on, boolean toggle, boolean full, Runnable action) {
        boolean names = full || pref("labels", 1) == 1;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL | (full ? Gravity.TOP : Gravity.CENTER_VERTICAL));
        ImageView i = new ImageView(this);
        i.setImageDrawable(icon);
        int size = (int) (cell * (names ? .66f : .84f)), pad = size / 4;
        i.setPadding(pad, pad, pad, pad);
        i.setBackground(circle(on));
        box.addView(i, new LinearLayout.LayoutParams(size, size));
        if (names) {
            TextView t = marquee(label, 10.5f, false);
            if (full) { // trang Mở rộng: 2 dòng đứng yên, dễ đọc hơn chữ chạy
                t.setSingleLine(false);
                t.setMaxLines(2);
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setHorizontalFadingEdgeEnabled(false);
            }
            box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        press(box, () -> { if (toggle) i.setBackground(circle(!on)); action.run(); });
        return box;
    }

    private void flip(String cmdOn, String cmdOff, boolean on, String fallback) {
        if (!Shell.ready()) { open(fallback); return; }
        Shell.run(on ? cmdOff : cmdOn);
        later(this::refresh, 900);
        later(this::refresh, 2500);
    }

    private boolean global(String k) { return Settings.Global.getInt(getContentResolver(), k, 0) != 0; }
    private int sys(String k, int d) { return Settings.System.getInt(getContentResolver(), k, d); }
    private boolean canWrite() {
        if (Settings.System.canWrite(this)) return true;
        Toast.makeText(this, "Chưa cấp quyền chỉnh cài đặt", Toast.LENGTH_SHORT).show();
        return false;
    }
    private void open(Intent i) {
        closePanel();
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception e) { Toast.makeText(this, "Máy không mở được mục này", Toast.LENGTH_SHORT).show(); }
    }
    private void open(String action) { open(new Intent(action)); }
    private void later(Runnable r, int ms) { new Handler(getMainLooper()).postDelayed(r, ms); }

    // Android 14 không cho app đọc trạng thái Siêu tối (v3 văng lỗi ở đây) nên đọc qua Shizuku
    private void readState() {
        if (!Shell.ready()) return;
        new Thread(() -> {
            String[] l = Shell.read("settings get secure " + DIM + "; settings get secure " + DIMLV).split("\n");
            new Handler(getMainLooper()).post(() -> {
                if (l.length < 2) return;
                boolean changed = !l[0].equals(shellState.put(DIM, l[0]));
                changed |= !l[1].equals(shellState.put(DIMLV, l[1]));
                if (changed) later(this::refresh, 600);
            });
        }).start();
    }

    private void overlayDim(float level) {
        if (level <= 0) {
            if (dimView != null) { wm.removeView(dimView); dimView = null; }
            return;
        }
        if (dimView == null) {
            dimView = new View(this);
            WindowManager.LayoutParams l = params(-1);
            l.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.addView(dimView, l);
        }
        dimView.setBackgroundColor(Color.argb((int) (level * 215), 0, 0, 0));
    }

    float dimLevel() {
        if (Shell.ready()) {
            try { return Integer.parseInt(shellState.get(DIMLV).trim()) / 100f; } catch (Exception ignored) {}
        }
        return pref("dimLevel", 50) / 100f;
    }

    void setDimLevel(float v) {
        int n = Math.round(v * 100);
        getSharedPreferences("ui", 0).edit().putInt("dimLevel", n).apply();
        if (Shell.ready()) { shellState.put(DIMLV, "" + n); Shell.run("settings put secure " + DIMLV + " " + n); }
        else if (dimView != null) overlayDim(Math.max(.05f, v));
    }

    List<String> pins() {
        List<String> l = new ArrayList<>(Arrays.asList(getSharedPreferences("ui", 0).getString("main", MainActivity.MAIN).split(",")));
        l.remove("");
        return l;
    }

    private void togglePin(String id) {
        List<String> l = pins();
        boolean was = l.remove(id);
        if (!was) l.add(id);
        getSharedPreferences("ui", 0).edit().putString("main", String.join(",", l)).apply();
        haptic(HapticFeedbackConstants.LONG_PRESS);
        Toast.makeText(this, was ? "Đã chuyển sang trang Mở rộng" : "Đã ghim ra trang chính", Toast.LENGTH_SHORT).show();
        refresh();
    }

    // Mở tạm bảng gốc của máy, đóng lại thì tự chặn như cũ
    void stockPanel() {
        closePanel();
        hideBar();
        stockOpen = true;
        if (pref("block", 0) == 1 && Shell.ready()) Shell.run("cmd statusbar send-disable-flag none; cmd statusbar expand-settings");
        else performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
        later(() -> watchShade(0), 1500);
    }

    private void watchShade(int unknown) {
        AccessibilityNodeInfo n = getRootInActiveWindow();
        if (unknown < 5 && (n == null || "com.android.systemui".equals(String.valueOf(n.getPackageName())))) {
            later(() -> watchShade(n == null ? unknown + 1 : 0), 700);
            return;
        }
        stockOpen = false;
        if (pref("block", 0) == 1 && Shell.ready()) Shell.block(true);
        if (allowed()) showBar();
    }

    private final Map<Integer, long[]> waiting = new java.util.HashMap<>(); // nút -> {trạng thái mong muốn, hạn chờ}
    private boolean polling;

    private View t(String name, int res, boolean on, boolean toggle, boolean full, Runnable action) {
        long[] w = waiting.get(res);
        if (w != null && (on == (w[0] == 1) || SystemClock.uptimeMillis() > w[1])) {
            waiting.remove(res);
            if (on != (w[0] == 1)) toast(name + ": chưa xác nhận được trạng thái");
            w = null;
        }
        View v = tile(name, getDrawable(res), w != null ? w[0] == 1 : on, false, full, () -> {
            if (waiting.containsKey(res)) return;
            if (toggle) expect(res, !on);
            action.run();
            if (toggle) refresh();
        });
        if (w != null) {
            android.view.animation.AlphaAnimation blink = new android.view.animation.AlphaAnimation(1f, .35f);
            blink.setDuration(420);
            blink.setRepeatCount(-1);
            blink.setRepeatMode(android.view.animation.Animation.REVERSE);
            ((ViewGroup) v).getChildAt(0).startAnimation(blink);
        }
        return v;
    }

    private void expect(int res, boolean want) {
        waiting.put(res, new long[]{want ? 1 : 0, SystemClock.uptimeMillis() + 6000});
        if (!polling) { polling = true; later(this::poll, 350); }
    }

    private void poll() {
        polling = root != null && !waiting.isEmpty();
        if (!polling) { waiting.clear(); return; }
        refresh();
        later(this::poll, 600);
    }

    View custom(String id, boolean full) {
        View v;
        // một nút lỗi thì chỉ bỏ nút đó, không làm cả bảng không mở được (lỗi của v3)
        try { v = make(id, full); } catch (Exception e) { android.util.Log.e("CSUI", id, e); return null; }
        if (v != null && !id.equals("ringer") && pref("md_" + id, id.equals("hotspot") ? 1 : 0) == 1)
            v.setOnClickListener(x -> { // giữ hiệu ứng nhấn, chỉ đổi hành động: gửi tín hiệu cho MacroDroid
                haptic(HapticFeedbackConstants.CONFIRM);
                if (id.equals("hotspot")) {
                    if (waiting.containsKey(R.drawable.ic_hotspot)) return;
                    expect(R.drawable.ic_hotspot, !hot);
                    later(this::refresh, 50);
                }
                sendBroadcast(new Intent("vn.custom.sysui." + id.toUpperCase(java.util.Locale.ROOT)).setPackage("com.arlosoft.macrodroid"));
                later(this::refresh, 1000);
                later(this::refresh, 3000);
            });
        if (v != null) v.setOnLongClickListener(x -> { togglePin(id); return true; });
        return v;
    }

    void more(ScrollView sc, ViewGroup col) { scrolls[2] = sc; waves[2] = col; }

    private View controls() {
        FrameLayout g = new FrameLayout(this);
        boolean land = landscape();
        Rect sc = screen();
        gap = dp(pref("gap", 12));
        int cols = land ? 8 : 4;
        cell = land ? Math.min(dp(88), Math.min((sc.width() - dp(64) - gap * 7) / 8, (sc.height() - dp(80) - gap * 2) / 3))
                : (Math.min(sc.width(), dp(420)) - gap * 5) / 4;
        x0 = (sc.width() - cols * cell - (cols - 1) * gap) / 2;
        y0 = dp(land ? 36 : 70);
        boolean air = global(Settings.Global.AIRPLANE_MODE_ON), data = global("mobile_data"), bt = global("bluetooth_on");
        boolean wifi = getSystemService(WifiManager.class).isWifiEnabled();
        View net = new View(this);
        net.setBackground(glass(30));
        net.setClickable(true); // chạm khe giữa các nút không đóng bảng
        place(g, net, 0, 0, 2, 2, 0);
        place(g, t("Máy bay", R.drawable.ic_plane, air, true, false, () -> flip("cmd connectivity airplane-mode enable",
                "cmd connectivity airplane-mode disable", air, Settings.ACTION_AIRPLANE_MODE_SETTINGS)), 0, 0, 1, 1, dp(3));
        place(g, t("Di động", R.drawable.ic_data, data, true, false, () -> flip("svc data enable", "svc data disable",
                data, Settings.Panel.ACTION_INTERNET_CONNECTIVITY)), 1, 0, 1, 1, dp(3));
        place(g, t("Wi-Fi", R.drawable.ic_wifi, wifi, true, false, () -> flip("svc wifi enable", "svc wifi disable",
                wifi, Settings.Panel.ACTION_WIFI)), 0, 1, 1, 1, dp(3));
        place(g, t("Bluetooth", R.drawable.ic_bt, bt, true, false, () -> flip("cmd bluetooth_manager enable",
                "cmd bluetooth_manager disable", bt, Settings.ACTION_BLUETOOTH_SETTINGS)), 1, 1, 1, 1, dp(3));
        media(g);
        int n = 0;
        for (String id : pins()) {
            View v = custom(id, false);
            if (v == null) continue;
            if (n < 4) place(g, v, (land ? 6 : 0) + n % 2, (land ? 0 : 2) + n / 2, 1, 1, 0);
            else place(g, v, (n - 4) % cols, (land ? 2 : 4) + (n - 4) / cols, 1, 1, 0);
            n++;
        }
        place(g, new Slider((float) Math.sqrt(sys(Settings.System.SCREEN_BRIGHTNESS, 64) / 255f), R.drawable.ic_sun, false, false, v -> {
            if (!Settings.System.canWrite(this)) return;
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(1, (int) (v * v * 255)));
        }), land ? 4 : 2, land ? 0 : 2, 1, 2, 0);
        AudioManager am = getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        volume = new Slider(am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max, outputIcon(), false, false,
                v -> am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v * max), 0));
        place(g, volume, land ? 5 : 3, land ? 0 : 2, 1, 2, 0);
        g.setPadding(0, 0, 0, dp(48));
        waves[1] = g;
        Scroll s = new Scroll();
        s.addView(g);
        scrolls[1] = s;
        return s;
    }

    // Icon âm lượng theo thiết bị đang phát
    private int outputIcon() {
        int icon = R.drawable.ic_vol;
        for (AudioDeviceInfo d : getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int k = d.getType();
            if (k == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || k == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || k == AudioDeviceInfo.TYPE_BLE_SPEAKER || k == AudioDeviceInfo.TYPE_HEARING_AID) return R.drawable.ic_bt_audio;
            if (k == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || k == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || k == AudioDeviceInfo.TYPE_USB_HEADSET) icon = R.drawable.ic_headphones;
        }
        return icon;
    }

    private void syncVolume() {
        if (volume == null || root == null) return;
        AudioManager am = getSystemService(AudioManager.class);
        volume.set(am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), outputIcon());
    }

    private final AudioDeviceCallback audioCb = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { later(BarService.this::syncVolume, 600); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { later(BarService.this::syncVolume, 600); }
    };

    private View make(String id, boolean full) {
        if (id.startsWith("app:")) {
            More.App a = More.find(id);
            return a == null ? null : tile(a.label, a.drawable(), false, false, full, () -> {
                if (!Shell.ready()) { Toast.makeText(this, "Cần Shizuku", Toast.LENGTH_SHORT).show(); return; }
                String c = "'" + id.substring(4) + "'";
                closePanel();
                Shell.run("cmd statusbar add-tile " + c + " && sleep 1 && cmd statusbar click-tile " + c);
            });
        }
        String name = MainActivity.name(id);
        switch (id) {
            case "rotate": {
                boolean on = sys(Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
                return t(name, R.drawable.ic_rotate, on, true, full, () -> {
                    if (!Settings.System.canWrite(this) && Shell.ready()) Shell.run("settings put system accelerometer_rotation " + (on ? 0 : 1));
                    else if (canWrite()) Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, on ? 0 : 1);
                    later(this::refresh, 700);
                });
            }
            case "dnd": {
                boolean on = Notes.me != null && Notes.me.getCurrentInterruptionFilter() != NotificationListenerService.INTERRUPTION_FILTER_ALL;
                return t(name, R.drawable.ic_dnd, on, true, full, () -> {
                    if (Notes.me != null) Notes.me.requestInterruptionFilter(on ? NotificationListenerService.INTERRUPTION_FILTER_ALL
                            : NotificationListenerService.INTERRUPTION_FILTER_PRIORITY);
                });
            }
            case "torch": return t(name, R.drawable.ic_torch, torch, true, full, () -> {
                try { getSystemService(CameraManager.class).setTorchMode("0", !torch); } catch (Exception ignored) {}
            });
            case "location": {
                boolean on = getSystemService(android.location.LocationManager.class).isLocationEnabled();
                return t(name, R.drawable.ic_location, on, true, full, () -> flip("cmd location set-location-enabled true",
                        "cmd location set-location-enabled false", on, Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            }
            case "saver": {
                boolean on = getSystemService(PowerManager.class).isPowerSaveMode();
                return t(name, R.drawable.ic_saver, on, true, full, () -> {
                    if (!on && charging) { toast("Đang sạc nên máy không cho bật tiết kiệm pin"); later(this::refresh, 300); }
                    else flip("cmd power set-mode 1", "cmd power set-mode 0", on, Settings.ACTION_BATTERY_SAVER_SETTINGS);
                });
            }
            case "dark": {
                boolean on = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                return t(name, R.drawable.ic_moon, on, true, full, () -> flip("cmd uimode night yes", "cmd uimode night no",
                        on, Settings.ACTION_DISPLAY_SETTINGS));
            }
            case "camera": return t(name, R.drawable.ic_camera, false, false, full, () -> open(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
            case "shot": return t(name, R.drawable.ic_shot, false, false, full, () -> {
                closePanel();
                later(() -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT), 400);
            });
            case "lock": return t(name, R.drawable.ic_lock, false, false, full, () -> { closePanel(); performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); });
            case "power": return t(name, R.drawable.ic_power, false, false, full, () -> { closePanel(); performGlobalAction(GLOBAL_ACTION_POWER_DIALOG); });
            case "gear": return t(name, R.drawable.ic_gear, false, false, full, () -> open(new Intent(this, MainActivity.class)));
            case "nfc": {
                android.nfc.NfcAdapter nfc = android.nfc.NfcAdapter.getDefaultAdapter(this);
                boolean on = nfc != null && nfc.isEnabled();
                return t(name, R.drawable.ic_nfc, on, true, full, () -> flip("svc nfc enable", "svc nfc disable", on, Settings.ACTION_NFC_SETTINGS));
            }
            case "ringer": {
                int m = getSystemService(AudioManager.class).getRingerMode();
                return t(m == 2 ? "Chuông" : m == 1 ? "Rung" : "Im lặng", R.drawable.ic_ringer, m != 2, false, full, () -> ringer(m == 2 ? 1 : m == 1 ? 0 : 2));
            }
            case "night": return secure(name, R.drawable.ic_night, "night_display_activated", Settings.ACTION_NIGHT_DISPLAY_SETTINGS, full);
            case "invert": return secure(name, R.drawable.ic_invert, "accessibility_display_inversion_enabled", Settings.ACTION_ACCESSIBILITY_SETTINGS, full);
            case "gray": {
                String k = "accessibility_display_daltonizer";
                boolean on = Settings.Secure.getInt(getContentResolver(), k + "_enabled", 0) == 1;
                return t(name, R.drawable.ic_gray, on, true, full, () -> flip("settings put secure " + k + " 0; settings put secure " + k + "_enabled 1",
                        "settings put secure " + k + "_enabled 0", on, Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
            case "dim": {
                boolean on = Shell.ready() ? "1".equals(shellState.get(DIM)) : dimView != null;
                return t(name, R.drawable.ic_dim, on, true, full, () -> {
                    if (Shell.ready()) {
                        overlayDim(0);
                        shellState.put(DIM, on ? "0" : "1");
                        Shell.run("settings put secure " + DIM + (on ? " 0" : " 1"));
                    } else overlayDim(on ? 0 : Math.max(.05f, dimLevel())); // không có Shizuku: tự phủ lớp tối
                    later(this::refresh, 500);
                });
            }
            case "cast": return t(name, R.drawable.ic_cast, false, false, full, () -> open(Settings.ACTION_CAST_SETTINGS));
            case "alarm": return t(name, R.drawable.ic_alarm, false, false, full, () -> open(android.provider.AlarmClock.ACTION_SHOW_ALARMS));
            case "calc": return t(name, R.drawable.ic_calc, false, false, full,
                    () -> open(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)));
            case "datasaver": {
                boolean on = getSystemService(ConnectivityManager.class).getRestrictBackgroundStatus() == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED;
                return t(name, R.drawable.ic_datasaver, on, true, full, () -> flip("cmd netpolicy set restrict-background true",
                        "cmd netpolicy set restrict-background false", on, Settings.ACTION_DATA_USAGE_SETTINGS));
            }
            case "hotspot": return t(name, R.drawable.ic_hotspot, hot, true, full, this::hotspot);
            default: return null;
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void ringer(int next) {
        if (!Shell.ready()) { open(Settings.ACTION_SOUND_SETTINGS); return; }
        toast(next == 2 ? "Chuông" : next == 1 ? "Rung" : "Im lặng"); // báo ngay, lệnh chạy sau
        new Thread(() -> {
            String out = Shell.read("CLASSPATH='" + getPackageCodePath() + "' app_process /system/bin vn.custom.sysui.Ringer " + next + " 2>&1").trim();
            later(() -> {
                if (!out.endsWith("OK")) toast("Lỗi đổi chuông: " + out);
                refresh();
            }, 200);
        }).start();
    }

    private static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private void hotspot() {
        if (!Shell.ready()) { open(Settings.ACTION_WIRELESS_SETTINGS); return; }
        boolean was = hot;
        SharedPreferences ui = getSharedPreferences("ui", 0);
        String name = ui.getString("apName", Build.MODEL), pass = ui.getString("apPass", "");
        if (pass.length() < 8) {
            pass = String.valueOf(10000000 + new java.security.SecureRandom().nextInt(90000000));
            ui.edit().putString("apPass", pass).apply();
        }
        Shell.run(was ? "cmd wifi stop-softap" : "cmd wifi start-softap " + quote(name) + " wpa2 " + quote(pass));
        if (!was) toast("Hotspot: " + name + " · mật khẩu: " + pass);
        later(() -> { if (hot == was) toast("Máy không nhận lệnh hotspot"); refresh(); }, 4000);
    }

    private void openPlayer() {
        MediaController m = player;
        if (m == null) return;
        if (m.getSessionActivity() != null) send(m.getSessionActivity());
        else {
            Intent i = getPackageManager().getLaunchIntentForPackage(m.getPackageName());
            if (i != null) open(i);
        }
    }

    private long position(PlaybackState st, long len) {
        if (st == null) return 0;
        long at = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING)
            at += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
        return Math.max(0, Math.min(at, len));
    }

    // Thẻ nhạc ghim trên danh sách thông báo
    private View nowPlaying() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glass(28));
        card.setPadding(dp(14), dp(14), dp(14), dp(6));
        LinearLayout top = new LinearLayout(this), names = new LinearLayout(this), line = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        names.setOrientation(LinearLayout.VERTICAL);
        ImageView cover = art(16);
        TextView title = marquee("", 16, true), artist = marquee("", 13, false);
        title.setGravity(Gravity.START);
        artist.setGravity(Gravity.START);
        artist.setAlpha(.7f);
        names.addView(title, new LinearLayout.LayoutParams(-1, -2));
        names.addView(artist, new LinearLayout.LayoutParams(-1, -2));
        top.addView(cover, new LinearLayout.LayoutParams(dp(68), dp(68)));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
        nl.leftMargin = dp(14);
        top.addView(names, nl);
        press(top, this::openPlayer);
        card.addView(top, new LinearLayout.LayoutParams(-1, -2));
        TextView from = text("0:00", 11, false), end = text("0:00", 11, false);
        SeekBar seek = new SeekBar(this);
        android.content.res.ColorStateList white = android.content.res.ColorStateList.valueOf(Color.WHITE);
        seek.setProgressTintList(white);
        seek.setThumbTintList(white);
        seek.setProgressBackgroundTintList(white);
        line.addView(from);
        line.addView(seek, new LinearLayout.LayoutParams(0, dp(36), 1));
        line.addView(end);
        card.addView(line, new LinearLayout.LayoutParams(-1, -2));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) from.setText(mmss(v)); }
            public void onStartTrackingTouch(SeekBar b) { b.setActivated(true); }
            public void onStopTrackingTouch(SeekBar b) {
                b.setActivated(false);
                if (player != null) player.getTransportControls().seekTo(b.getProgress());
                bounce(card);
            }
        });
        card.addView(controlsRow(), new LinearLayout.LayoutParams(-1, dp(46)));
        ImageView play = mPlay;
        Runnable tick = () -> {
            if (player == null || seek.isActivated()) return;
            int at = (int) position(player.getPlaybackState(), seek.getMax());
            seek.setProgress(at);
            from.setText(mmss(at));
        };
        noteBind = () -> {
            String a = meta(player, MediaMetadata.METADATA_KEY_TITLE, "Không phát"), b = meta(player, MediaMetadata.METADATA_KEY_ARTIST, "");
            if (!TextUtils.equals(a, title.getText())) title.setText(a);
            if (!TextUtils.equals(b, artist.getText())) artist.setText(b);
            MediaMetadata md = player == null ? null : player.getMetadata();
            Bitmap pic = null;
            long len = 0;
            if (md != null) {
                pic = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (pic == null) pic = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                len = Math.max(0, md.getLong(MediaMetadata.METADATA_KEY_DURATION));
            }
            cover.setImageBitmap(pic);
            seek.setMax((int) len);
            end.setText(mmss(len));
            play.setImageResource(playing() ? R.drawable.ic_pause : R.drawable.ic_play);
            tick.run();
        };
        noteBind.run();
        card.post(new Runnable() {
            public void run() {
                if (!card.isAttachedToWindow()) return;
                tick.run();
                card.postDelayed(this, 500);
            }
        });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.topMargin = l.bottomMargin = dp(8);
        card.setLayoutParams(l);
        return card;
    }

    private View secure(String name, int res, String key, String fallback, boolean full) {
        boolean on = Settings.Secure.getInt(getContentResolver(), key, 0) == 1;
        return t(name, res, on, true, full, () -> flip("settings put secure " + key + " 1", "settings put secure " + key + " 0", on, fallback));
    }

    private MediaController current() {
        try {
            List<MediaController> all = getSystemService(MediaSessionManager.class)
                    .getActiveSessions(new ComponentName(this, Notes.class));
            for (MediaController m : all)
                if (m.getPlaybackState() != null && m.getPlaybackState().getState() == PlaybackState.STATE_PLAYING) return m;
            return all.isEmpty() ? null : all.get(0);
        } catch (SecurityException e) { return null; }
    }

    private String meta(MediaController m, String key, String d) {
        if (m == null || m.getMetadata() == null) return d;
        String v = m.getMetadata().getString(key);
        return v == null ? d : v;
    }

    private ImageView art(int radius) {
        ImageView i = new ImageView(this);
        i.setBackground(glass(radius));
        i.setClipToOutline(true);
        i.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return i;
    }

    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { bindMedia(); }
        @Override public void onMetadataChanged(MediaMetadata m) { bindMedia(); }
    };

    private void watch(MediaController m) {
        if (player != null) player.unregisterCallback(mediaCb);
        player = m;
        if (m != null) m.registerCallback(mediaCb, new Handler(getMainLooper()));
    }

    private boolean playing() {
        PlaybackState s = player == null ? null : player.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private void bindMedia() {
        if (noteBind != null) noteBind.run();
        if (mTitle == null) return;
        String title = meta(player, MediaMetadata.METADATA_KEY_TITLE, "Không phát");
        String artist = meta(player, MediaMetadata.METADATA_KEY_ARTIST, "");
        if (!TextUtils.equals(title, mTitle.getText())) mTitle.setText(title);
        if (!TextUtils.equals(artist, mArtist.getText())) mArtist.setText(artist);
        Bitmap b = null;
        if (player != null && player.getMetadata() != null) {
            b = player.getMetadata().getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = player.getMetadata().getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        mArt.setImageBitmap(b);
        mPlay.setImageResource(playing() ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private void bounce(View v) {
        v.animate().cancel();
        v.animate().scaleX(1.045f).scaleY(1.045f).setDuration(110).setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> v.animate().scaleX(1).scaleY(1).setDuration(380).setInterpolator(new OvershootInterpolator(3f)).start()).start();
    }

    private View controlsRow() {
        LinearLayout row = new LinearLayout(this);
        int[] res = {R.drawable.ic_prev, R.drawable.ic_play, R.drawable.ic_next};
        for (int k = 0; k < 3; k++) {
            final int key = k;
            ImageView b = new ImageView(this);
            b.setImageResource(res[k]);
            int pad = dp(k == 1 ? 4 : 9);
            b.setPadding(0, pad, 0, pad);
            if (k == 1) mPlay = b;
            press(b, () -> {
                if (player == null) return;
                View box = (View) row.getParent();
                if (box != null) bounce(box.getBackground() != null ? box : row);
                MediaController.TransportControls c = player.getTransportControls();
                if (key == 0) c.skipToPrevious();
                else if (key == 2) c.skipToNext();
                else {
                    boolean was = playing();
                    if (was) c.pause(); else c.play();
                    b.setImageResource(was ? R.drawable.ic_play : R.drawable.ic_pause);
                }
            });
            row.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return row;
    }

    private void media(FrameLayout g) {
        watch(current());
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(8));
        card.setBackground(glass(30));
        int size = Math.max(dp(34), Math.min(dp(96), 2 * cell + gap - dp(110)));
        mArt = art(14);
        mTitle = marquee("", 14, true);
        mArtist = marquee("", 11.5f, false);
        mArtist.setAlpha(.7f);
        card.addView(mArt, new LinearLayout.LayoutParams(size, size));
        card.addView(mTitle, new LinearLayout.LayoutParams(-1, -2));
        card.addView(mArtist, new LinearLayout.LayoutParams(-1, -2));
        card.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1)); // đẩy nút xuống đáy ô
        card.addView(controlsRow(), new LinearLayout.LayoutParams(-1, dp(44)));
        bindMedia();
        press(card, () -> swap(3));
        place(g, card, 2, 0, 2, 2, 0);
    }

    private static String mmss(long ms) { return String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60); }

    private View playerView() {
        watch(current());
        boolean land = landscape();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int size = land ? Math.min(screen().height() - dp(100), dp(260)) : Math.min(screen().width() - dp(90), dp(280));
        mArt = art(30);
        mTitle = marquee("", 22, true);
        mArtist = marquee("", 16, false);
        SeekBar seek = new SeekBar(this);
        TextView time = text("", 12, false);
        time.setGravity(Gravity.CENTER);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) time.setText(mmss(v) + " / " + mmss(b.getMax())); }
            public void onStartTrackingTouch(SeekBar b) { b.setActivated(true); }
            public void onStopTrackingTouch(SeekBar b) {
                b.setActivated(false);
                if (player != null) player.getTransportControls().seekTo(b.getProgress());
            }
        });
        if (!land) col.addView(mArt, new LinearLayout.LayoutParams(size, size));
        col.addView(mTitle, new LinearLayout.LayoutParams(-1, -2));
        col.addView(mArtist, new LinearLayout.LayoutParams(-1, -2));
        col.addView(seek, new LinearLayout.LayoutParams(-1, dp(40)));
        col.addView(time, new LinearLayout.LayoutParams(-1, -2));
        col.addView(controlsRow(), new LinearLayout.LayoutParams(-1, dp(60)));
        TextView app = text("Mở app phát nhạc", 15, true);
        app.setPadding(dp(22), dp(10), dp(22), dp(10));
        app.setBackground(glass(30));
        press(app, this::openPlayer);
        col.addView(app, new LinearLayout.LayoutParams(-2, -2));
        bindMedia();
        col.post(new Runnable() {
            public void run() {
                if (!col.isAttachedToWindow()) return;
                PlaybackState st = player == null ? null : player.getPlaybackState();
                if (st != null && player.getMetadata() != null && !seek.isActivated()) {
                    long len = player.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
                    long at = st.getPosition();
                    if (st.getState() == PlaybackState.STATE_PLAYING)
                        at += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
                    at = Math.max(0, Math.min(at, len));
                    seek.setMax((int) len);
                    seek.setProgress((int) at);
                    time.setText(mmss(at) + " / " + mmss(len));
                }
                col.postDelayed(this, 500);
            }
        });
        waves[3] = col;
        if (!land) {
            col.setPadding(dp(28), dp(64), dp(28), dp(20));
            return col;
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(56), dp(24), dp(56), dp(24));
        row.addView(mArt, new LinearLayout.LayoutParams(size, size));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.leftMargin = dp(36);
        row.addView(col, l);
        return row;
    }

    private View notifications() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(56), dp(16), dp(48));
        TextView date = text(now("EEEE, d MMMM"), 16, true);
        date.setGravity(Gravity.CENTER);
        col.addView(date);
        col.addView(bigClock());
        watch(current());
        npCard = player != null && player.getMetadata() != null;
        View music = npCard ? nowPlaying() : null;
        if (music != null && !landscape()) col.addView(music);
        List<StatusBarNotification> all = notes();
        if (npCard) all.removeIf(n -> n.getNotification().extras.containsKey(Notification.EXTRA_MEDIA_SESSION));
        TextView clear = text(Notes.me == null ? "Cấp quyền đọc thông báo" : all.isEmpty() ? "Không có thông báo" : "✕  Xóa tất cả", 14, true);
        clear.setGravity(Gravity.END);
        clear.setPadding(dp(8), dp(12), dp(8), dp(12));
        press(clear, () -> {
            if (Notes.me == null) open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            else { Notes.me.cancelAllNotifications(); later(this::refresh, 250); }
        });
        col.addView(clear);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        fill(list);
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            v.setAlpha(0);
            v.setTranslationY(dp(40));
            v.animate().alpha(1).translationY(0).setStartDelay(40L * Math.min(i, 8)).setDuration(320).start();
        }
        Scroll sc = new Scroll();
        sc.addView(list);
        scrolls[0] = sc;
        if (!landscape()) {
            col.addView(sc);
            waves[0] = col;
            return col;
        }
        // Xoay ngang: đồng hồ bên trái, danh sách thông báo bên phải
        col.setPadding(0, 0, 0, 0);
        col.setGravity(Gravity.CENTER);
        clear.setGravity(Gravity.CENTER);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(40), dp(32), dp(40), dp(32));
        row.addView(col, new LinearLayout.LayoutParams(0, -1, .36f));
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, .64f);
        l.leftMargin = dp(24);
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        if (music != null) side.addView(music);
        side.addView(sc);
        row.addView(side, l);
        waves[0] = row;
        return row;
    }

    private View bigClock() {
        int st = pref("clock", 0), a = accent();
        TextView t = text(now(st == 2 ? "HH\nmm" : "HH:mm"), landscape() ? 64 : st == 2 ? 84 : 92, false);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create(st == 1 ? "sans-serif-black" : "sans-serif-thin", Typeface.NORMAL));
        t.setLetterSpacing(-.04f);
        t.setLineSpacing(0, .85f);
        t.setFontFeatureSettings("tnum");
        int soft = Color.rgb((Color.red(a) + 510) / 3, (Color.green(a) + 510) / 3, (Color.blue(a) + 510) / 3);
        t.getPaint().setShader(new LinearGradient(0, 0, 0, t.getTextSize() * (st == 2 ? 2 : 1.2f), Color.WHITE, soft, Shader.TileMode.CLAMP));
        return t;
    }

    private boolean quiet(StatusBarNotification n) {
        if (n.getNotification().extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true;
        NotificationListenerService.Ranking r = new NotificationListenerService.Ranking();
        return Notes.me != null && Notes.me.getCurrentRanking().getRanking(n.getKey(), r)
                && r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT;
    }

    private void fill(LinearLayout list) {
        list.removeAllViews();
        List<StatusBarNotification> all = notes(), low = new ArrayList<>();
        all.sort((x, y) -> Long.compare(y.getPostTime(), x.getPostTime()));
        Map<String, List<StatusBarNotification>> groups = new LinkedHashMap<>();
        for (StatusBarNotification n : all) {
            if (npCard && n.getNotification().extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) continue;
            if (quiet(n)) low.add(n);
            else groups.computeIfAbsent(n.getPackageName(), k -> new ArrayList<>()).add(n);
        }
        if (!low.isEmpty()) groups.put("quiet", low);
        for (Map.Entry<String, List<StatusBarNotification>> g : groups.entrySet()) {
            List<StatusBarNotification> items = g.getValue();
            String key = g.getKey();
            if (key.equals("quiet")) list.addView(text("Im lặng", 13, false));
            if (items.size() == 1) list.addView(noteCard(items.get(0), list, null));
            else if (!expanded.contains(key)) {
                list.addView(stackCard(items, list, key));
                for (int i = 1; i <= 2; i++) {
                    View edge = new View(this);
                    edge.setBackground(glass(8));
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, dp(10));
                    l.leftMargin = l.rightMargin = dp(14 * i);
                    l.bottomMargin = i == 2 ? dp(12) : 0;
                    list.addView(edge, l);
                }
            } else {
                list.addView(header("▴  Thu gọn", list, key));
                for (StatusBarNotification n : items) list.addView(noteCard(n, list, null));
            }
        }
    }

    private final Map<String, Integer> stackAt = new java.util.HashMap<>();

    // Thẻ trên cùng của một chồng: vuốt lên xem thông báo cũ hơn, vuốt xuống quay lại
    private View stackCard(List<StatusBarNotification> items, LinearLayout list, String key) {
        int i = Math.floorMod(stackAt.getOrDefault(key, 0), items.size());
        View card = noteCard(items.get(i), list, () -> expand(list, key));
        ((LinearLayout.LayoutParams) card.getLayoutParams()).bottomMargin = 0;
        TextView head = (TextView) ((LinearLayout) card).getChildAt(0);
        head.setText(head.getText() + "  ·  " + (i + 1) + "/" + items.size() + "  ↕");
        card.setTag((java.util.function.IntConsumer) dir -> {
            haptic(HapticFeedbackConstants.CLOCK_TICK);
            card.animate().translationY(-dir * dp(46)).alpha(0).setDuration(120).withEndAction(() -> {
                int pos = list.indexOfChild(card);
                if (pos < 0) return;
                stackAt.put(key, i + dir);
                View next = stackCard(items, list, key);
                list.removeViewAt(pos);
                list.addView(next, pos);
                next.setTranslationY(dir * dp(46));
                next.setAlpha(0);
                next.animate().translationY(0).alpha(1).setDuration(300).setInterpolator(new OvershootInterpolator(1.4f)).start();
            }).start();
        });
        return card;
    }

    private TextView header(String label, LinearLayout list, String key) {
        TextView t = text(label, 13, true);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        press(t, () -> expand(list, key));
        return t;
    }

    private void expand(LinearLayout list, String key) {
        if (!expanded.remove(key)) expanded.add(key);
        TransitionManager.beginDelayedTransition(list);
        fill(list);
    }

    private View noteCard(StatusBarNotification n, LinearLayout list, Runnable tap) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glass(22));
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        String app = n.getPackageName();
        try { app = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(app, 0)).toString(); }
        catch (Exception ignored) {}
        Bundle x = n.getNotification().extras;
        TextView head = text(app, 12, false);
        head.setTextColor(0xB3FFFFFF);
        try {
            Drawable logo = getPackageManager().getApplicationIcon(n.getPackageName());
            logo.setBounds(0, 0, dp(22), dp(22));
            head.setCompoundDrawablesRelative(logo, null, null, null);
            head.setCompoundDrawablePadding(dp(8));
            head.setGravity(Gravity.CENTER_VERTICAL);
        } catch (Exception ignored) {}
        card.addView(head);
        card.addView(text(String.valueOf(x.getCharSequence(Notification.EXTRA_TITLE, "")), 15, true));
        TextView body = text(String.valueOf(x.getCharSequence(Notification.EXTRA_TEXT, "")), 14, false);
        body.setMaxLines(3);
        card.addView(body);
        if (n.getNotification().actions != null) {
            LinearLayout row = new LinearLayout(this);
            for (Notification.Action act : n.getNotification().actions) {
                if (act.getRemoteInputs() != null) continue;
                TextView b = marquee(String.valueOf(act.title), 13, true);
                b.setPadding(0, dp(10), 0, dp(2));
                press(b, () -> send(act.actionIntent));
                row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
            }
            card.addView(row);
        }
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2);
        l.bottomMargin = dp(10);
        card.setLayoutParams(l);
        final float[] s = new float[5]; // x, y lúc chạm, x và thời điểm gần nhất, vận tốc
        card.setOnTouchListener((v, e) -> {
            float dx = e.getRawX() - s[0], dy = e.getRawY() - s[1];
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                s[0] = e.getRawX(); s[1] = e.getRawY();
                s[2] = s[0]; s[3] = e.getEventTime(); s[4] = 0;
                v.animate().cancel();
                if (v.getTag() != null) v.getParent().requestDisallowInterceptTouchEvent(true); // không cuộn danh sách, không đóng bảng
            }
            else if (a == MotionEvent.ACTION_MOVE && v.getTag() != null && v.getTranslationX() == 0 && Math.abs(dy) > dp(8) && Math.abs(dy) > Math.abs(dx))
                v.setTranslationY(dy * .35f);
            else if (a == MotionEvent.ACTION_UP && v.getTag() != null && v.getTranslationX() == 0 && Math.abs(dy) > dp(32) && Math.abs(dy) > Math.abs(dx))
                ((java.util.function.IntConsumer) v.getTag()).accept(dy < 0 ? 1 : -1);
            else if (a == MotionEvent.ACTION_MOVE && (v.getTranslationX() != 0 || (Math.abs(dx) > dp(8) && Math.abs(dx) > Math.abs(dy)))) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                float dt = e.getEventTime() - s[3];
                if (dt > 0) s[4] = (e.getRawX() - s[2]) * 1000 / dt;
                s[2] = e.getRawX(); s[3] = e.getEventTime();
                float tx = Math.signum(dx) * Math.max(0, Math.abs(dx) - dp(8));
                if (!n.isClearable()) tx *= .25f;
                v.setTranslationX(tx);
                v.setAlpha(1 - Math.min(.6f, Math.abs(tx) / v.getWidth()));
            } else if (a == MotionEvent.ACTION_UP && n.isClearable() && (Math.abs(v.getTranslationX()) > v.getWidth() / 3f
                    || (Math.abs(s[4]) > dp(500) && s[4] * v.getTranslationX() > 0))) {
                haptic(HapticFeedbackConstants.CONFIRM);
                v.animate().translationX(Math.signum(v.getTranslationX()) * v.getWidth() * 1.2f).alpha(0).setDuration(170)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .withEndAction(() -> collapse(v, () -> {
                            if (Notes.me != null) Notes.me.cancelNotification(n.getKey());
                            later(() -> fill(list), 150);
                        })).start();
            } else if (a == MotionEvent.ACTION_UP && Math.abs(dx) < dp(8) && Math.abs(dy) < dp(8)) {
                if (tap != null) tap.run(); else send(n.getNotification().contentIntent);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.animate().translationY(0);
                v.animate().translationX(0).alpha(1).setDuration(300).setInterpolator(new OvershootInterpolator(1.2f)).start();
            }
            return true;
        });
        return card;
    }

    // Thu chiều cao về 0 để các thẻ dưới trượt lên, không bị giật
    private void collapse(View v, Runnable done) {
        LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) v.getLayoutParams();
        int h = v.getHeight(), m = l.bottomMargin;
        ValueAnimator a = ValueAnimator.ofFloat(1, 0);
        a.setDuration(220);
        a.setInterpolator(new PathInterpolator(.2f, 0, 0, 1));
        a.addUpdateListener(x -> {
            float k = (float) x.getAnimatedValue();
            l.height = Math.max(1, (int) (h * k));
            l.bottomMargin = (int) (m * k);
            v.requestLayout();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator x) { v.setVisibility(View.GONE); done.run(); }
        });
        a.start();
    }

    private void send(PendingIntent pi) {
        if (pi == null) return;
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        try { pi.send(this, 0, null, null, null, null, o.toBundle()); closePanel(); }
        catch (PendingIntent.CanceledException ignored) {}
    }

    class Slider extends View {
        private float val, last;
        private int step;
        private boolean touching;
        private final boolean flat, lazy; // flat: nằm ngang; lazy: chỉ áp dụng khi thả tay
        private Drawable ic;
        private final Consumer<Float> on;
        private final Paint paint = new Paint(1);

        Slider(float value, int res, boolean flat, boolean lazy, Consumer<Float> change) {
            super(BarService.this);
            this.flat = flat;
            this.lazy = lazy;
            on = change;
            set(value, res);
            setBackground(glass(30));
            setClipToOutline(true);
        }

        void set(float value, int res) {
            if (touching) return;
            val = Math.max(0, Math.min(1, value));
            ic = BarService.this.getDrawable(res).mutate();
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight(), s = dp(26);
            paint.setColor(0xEEFFFFFF);
            if (flat) c.drawRect(0, 0, w * val, h, paint);
            else c.drawRect(0, h * (1 - val), w, h, paint);
            int l = flat ? dp(16) : (w - s) / 2, top = flat ? (h - s) / 2 : h - s - dp(18);
            ic.setBounds(l, top, l + s, top + s);
            ic.setTint((flat ? val * w > dp(30) : val > .25f) ? 0xFF555555 : Color.WHITE);
            ic.draw(c);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            int a = e.getActionMasked();
            float at = flat ? e.getX() : -e.getY();
            if (a == MotionEvent.ACTION_DOWN) touching = true;
            else if (a == MotionEvent.ACTION_MOVE) {
                val = Math.max(0, Math.min(1, val + (at - last) / (flat ? getWidth() : getHeight())));
                if ((int) (val * 16) != step) { step = (int) (val * 16); haptic(HapticFeedbackConstants.CLOCK_TICK); }
                if (!lazy) on.accept(val);
                invalidate();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                touching = false;
                if (lazy) on.accept(val);
            }
            last = at;
            return true;
        }
    }

    private class StatusIcons extends View {
        private final Paint paint = new Paint(1);
        StatusIcons() { super(BarService.this); }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            c.scale(d, d);
            SignalStrength s = getContext().getSystemService(TelephonyManager.class).getSignalStrength();
            int bars = s == null ? 0 : s.getLevel();
            for (int i = 0; i < 4; i++) {
                paint.setColor(i < bars ? Color.WHITE : 0x55FFFFFF);
                c.drawRoundRect(i * 5, 10 - i * 2.6f, i * 5 + 3.4f, 13, 1, 1, paint);
            }
            ConnectivityManager cm = getContext().getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                Drawable w = getContext().getDrawable(R.drawable.ic_wifi);
                w.setBounds(23, 0, 39, 16);
                w.draw(c);
            }
            paint.setColor(0x66FFFFFF);
            c.drawRoundRect(43, 1.5f, 69, 14.5f, 4, 4, paint);
            c.drawRoundRect(70, 5.5f, 72, 10.5f, 1, 1, paint);
            c.save();
            c.clipRect(43, 0, 43 + 26 * level / 100f, 16);
            paint.setColor(charging ? 0xFF30D158 : level <= 20 ? 0xFFFF453A : Color.WHITE);
            c.drawRoundRect(43, 1.5f, 69, 14.5f, 4, 4, paint);
            c.restore();
            paint.setColor(Color.BLACK);
            paint.setTextSize(10);
            paint.setFakeBoldText(true);
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(String.valueOf(level), 56, 11.6f, paint);
            paint.setFakeBoldText(false);
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        // Xoay màn hình: dựng lại theo chiều mới, đang mở thì giữ nguyên trang
        if (c.orientation == orient) { refresh(); update(); return; } // đổi sáng/tối: không đóng bảng
        orient = c.orientation;
        boolean was = root != null && p > .5f;
        closePanel();
        hideBar();
        if (!allowed()) return;
        showBar();
        if (was) { openPanel(); if (root != null) setP(1); }
    }

    @Override public void onDestroy() {
        if (wm != null) {
            closePanel();
            hideBar();
            overlayDim(0);
            getSystemService(AudioManager.class).unregisterAudioDeviceCallback(audioCb);
            if (Shell.ready()) Shell.block(false);
            if (touch != null) touch.destroy();
            unregisterReceiver(receiver);
            getSystemService(CameraManager.class).unregisterTorchCallback(torchCb);
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCb);
        }
        me = null;
        super.onDestroy();
    }

    // Launcher kéo bảng gốc xuống -> đóng nó, mở bảng của mình
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        startTouch();
        if (stockOpen || reading || root != null || pref("home", 1) == 0 || getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        AccessibilityNodeInfo n = getRootInActiveWindow();
        if (n == null || !"com.android.systemui".equals(String.valueOf(n.getPackageName()))) return;
        for (String id : new String[]{"notification_panel", "notification_stack_scroller", "qs_frame"}) {
            if (n.findAccessibilityNodeInfosByViewId("com.android.systemui:id/" + id).isEmpty()) continue;
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            mode = pref("homeMode", 0);
            openPanel();
            animateTo(1);
            return;
        }
    }
    @Override public void onInterrupt() {}
}
