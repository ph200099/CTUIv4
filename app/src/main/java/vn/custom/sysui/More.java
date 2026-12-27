package vn.custom.sysui;

import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.service.quicksettings.TileService;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Trang "Mở rộng": mọi chức năng chưa ghim ra trang chính, kể cả ô của app khác. */
class More {
    private static final String[][] GROUPS = {
            {"Màn hình", "dim,night,dark,invert,gray,rotate,cast"},
            {"Kết nối", "hotspot,nfc,location,datasaver"},
            {"Âm thanh và pin", "ringer,dnd,saver"},
            {"Công cụ", "torch,camera,shot,lock,power,alarm,calc,gear"}};

    static class App {
        String id, label;
        Drawable icon;
        Drawable drawable() { return icon.getConstantState() == null ? icon : icon.getConstantState().newDrawable().mutate(); }
    }

    private static volatile List<App> apps = new ArrayList<>();

    static App find(String id) {
        for (App a : apps) if (a.id.equals(id)) return a;
        return null;
    }

    // Đọc ở luồng phụ để không làm giật animation mở bảng
    static void load(Context c) {
        new Thread(() -> {
            PackageManager pm = c.getPackageManager();
            List<App> out = new ArrayList<>();
            for (ResolveInfo r : pm.queryIntentServices(new Intent(TileService.ACTION_QS_TILE), 0)) {
                ServiceInfo s = r.serviceInfo;
                if (!s.exported || s.packageName.equals("com.android.systemui")) continue;
                App a = new App();
                a.id = "app:" + new ComponentName(s.packageName, s.name).flattenToShortString();
                a.label = String.valueOf(r.loadLabel(pm));
                a.icon = r.loadIcon(pm);
                if (s.icon != 0) a.icon.mutate().setTint(Color.WHITE); // icon ô là hình đơn sắc
                out.add(a);
            }
            out.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
            apps = out;
        }).start();
    }

    static View page(BarService s) {
        boolean land = s.landscape();
        LinearLayout col = new LinearLayout(s);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(s.dp(land ? 40 : 16), s.dp(land ? 28 : 56), s.dp(land ? 40 : 16), s.dp(56));
        col.addView(s.text("Mở rộng", 24, true));
        TextView hint = s.text("Giữ một nút để ghim hoặc bỏ ghim khỏi trang chính", 12, false);
        hint.setAlpha(.65f);
        col.addView(hint);
        TextView stock = s.text("Mở bảng gốc của máy", 15, true);
        stock.setGravity(Gravity.CENTER);
        stock.setBackground(s.glass(30));
        s.press(stock, s::stockPanel);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, s.dp(48));
        l.topMargin = s.dp(14);
        col.addView(stock, l);
        List<String> pins = s.pins();
        for (String[] g : GROUPS) {
            List<View> views = new ArrayList<>();
            for (String id : g[1].split(",")) {
                View v = pins.contains(id) ? null : s.custom(id, true);
                if (v != null) views.add(v);
            }
            section(s, col, g[0], views);
            if (g[0].equals("Màn hình")) {
                col.addView(s.text("Độ đậm Siêu tối", 13, false));
                LinearLayout.LayoutParams d = new LinearLayout.LayoutParams(-1, s.dp(48));
                d.topMargin = s.dp(8);
                col.addView(s.new Slider(s.dimLevel(), R.drawable.ic_dim, true, true, s::setDimLevel), d);
            }
        }
        List<View> views = new ArrayList<>();
        for (App a : apps) if (!pins.contains(a.id)) views.add(s.custom(a.id, true));
        section(s, col, "Ô của ứng dụng", views);
        BarService.Scroll sc = s.new Scroll();
        sc.addView(col);
        s.more(sc, col);
        return sc;
    }

    private static void section(BarService s, LinearLayout col, String name, List<View> views) {
        if (views.isEmpty()) return;
        TextView head = s.text(name, 15, true);
        head.setPadding(0, s.dp(20), 0, s.dp(8));
        col.addView(head);
        int cols = s.landscape() ? 8 : 4;
        int w = (s.screen().width() - s.dp(s.landscape() ? 80 : 32)) / cols;
        GridLayout grid = new GridLayout(s);
        grid.setColumnCount(cols);
        for (View v : views) {
            GridLayout.LayoutParams l = new GridLayout.LayoutParams();
            l.width = w;
            l.height = -2;
            l.bottomMargin = s.dp(10);
            grid.addView(v, l);
        }
        col.addView(grid);
    }
}
